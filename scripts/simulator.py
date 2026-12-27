#!/usr/bin/env python3
"""
G2 Simulator for Tomato Live:
Creates 100 moving riders and 200 orders against a running instance, signs payment webhooks,
marks orders READY, lets the async dispatch worker assign them, accepts offers, and verifies
ZERO double assignment and ZERO rider capacity overflow.

Uses only Python standard library (no pip install needed).
Example:
    python scripts/simulator.py --base-url http://localhost:8080 --webhook-secret whsec_aiopen_r2_test
"""

import argparse
import hashlib
import hmac
import json
import random
import threading
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor, as_completed


def http_json(method, url, body=None, headers=None):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req_headers = {"Content-Type": "application/json"}
    if headers:
        req_headers.update(headers)
    req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8")
        try:
            payload = json.loads(raw)
        except Exception:
            payload = {"raw": raw}
        return e.code, payload


def sign_webhook(secret, raw_body_bytes):
    ts = str(int(time.time()))
    mac = hmac.new(secret.encode("utf-8"), f"{ts}.".encode("utf-8") + raw_body_bytes, hashlib.sha256).hexdigest()
    return f"t={ts},v1={mac}"


def main():
    parser = argparse.ArgumentParser(description="Tomato Live load simulator (100 riders, 200 orders)")
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--webhook-secret", default="whsec_aiopen_r2_test")
    parser.add_argument("--riders", type=int, default=100)
    parser.add_argument("--restaurants", type=int, default=15)
    parser.add_argument("--customers", type=int, default=40)
    parser.add_argument("--orders", type=int, default=200)
    parser.add_argument("--capacity", type=int, default=2)
    args = parser.parse_args()

    base = args.base_url.rstrip("/")
    center_lat, center_lng = 12.9716, 77.5946

    print(f"[1/4] Provisioning {args.riders} riders, {args.restaurants} restaurants, {args.customers} customers...")
    code, actors = http_json("POST", f"{base}/api/eval/actors", {
        "riders": args.riders,
        "restaurants": args.restaurants,
        "customers": args.customers,
        "near": {"lat": center_lat, "lng": center_lng},
        "rider_capacity": args.capacity,
    })
    if code != 200:
        raise RuntimeError(f"POST /api/eval/actors failed ({code}): {actors}")

    riders = actors["riders"]
    restaurants = actors["restaurants"]
    customers = actors["customers"]

    # Background thread keeping riders moving every 5 seconds
    stop_evt = threading.Event()
    rider_coords = {
        r["id"]: [center_lat + random.uniform(-0.015, 0.015), center_lng + random.uniform(-0.015, 0.015)]
        for r in riders
    }

    def ping_loop():
        while not stop_evt.is_set():
            def ping_one(r):
                c = rider_coords[r["id"]]
                c[0] += random.uniform(-0.0005, 0.0005)
                c[1] += random.uniform(-0.0005, 0.0005)
                http_json("POST", f"{base}/api/riders/{r['id']}/location",
                          {"lat": c[0], "lng": c[1], "speed_kmh": 22.0},
                          {"Authorization": f"Bearer {r['token']}"})
            with ThreadPoolExecutor(max_workers=16) as ex:
                list(ex.map(ping_one, riders))
            stop_evt.wait(5.0)

    ping_thread = threading.Thread(target=ping_loop, daemon=True)
    ping_thread.start()

    print(f"[2/4] Creating {args.orders} orders, firing signed payment webhooks, and marking READY...")
    created_orders = []
    lock = threading.Lock()

    def create_and_ready(i):
        cust = customers[i % len(customers)]
        rest = restaurants[i % len(restaurants)]
        total = round(random.uniform(120, 650), 2)
        idem = f"sim-{uuid.uuid4()}"
        code, order = http_json("POST", f"{base}/api/orders", {
            "restaurant_id": rest["id"],
            "items": [{"name": f"Dish-{i}", "qty": 1, "price": total}],
            "pickup": {"lat": center_lat + random.uniform(-0.01, 0.01), "lng": center_lng + random.uniform(-0.01, 0.01)},
            "dropoff": {"lat": center_lat + random.uniform(-0.02, 0.02), "lng": center_lng + random.uniform(-0.02, 0.02)},
        }, {"Authorization": f"Bearer {cust['token']}", "Idempotency-Key": idem})
        if code not in (200, 201):
            return False

        order_id = order["id"]
        wh_body = json.dumps({
            "id": f"evt_sim_{uuid.uuid4()}",
            "type": "payment.succeeded",
            "data": {"order_id": order_id, "amount": total},
        }).encode("utf-8")
        sig = sign_webhook(args.webhook_secret, wh_body)
        req = urllib.request.Request(
            f"{base}/api/payments/webhook",
            data=wh_body,
            headers={"Content-Type": "application/json", "X-Signature": sig},
            method="POST",
        )
        with urllib.request.urlopen(req, timeout=20):
            pass

        code_ready, _ = http_json("POST", f"{base}/api/orders/{order_id}/status",
                                  {"status": "READY"},
                                  {"Authorization": f"Bearer {rest['token']}"})
        if code_ready == 200:
            with lock:
                created_orders.append((order_id, rest["token"], cust["token"]))
            return True
        return False

    t0 = time.time()
    with ThreadPoolExecutor(max_workers=20) as ex:
        futs = [ex.submit(create_and_ready, i) for i in range(args.orders)]
        ok_count = sum(1 for f in as_completed(futs) if f.result())
    print(f"    -> {ok_count}/{args.orders} orders READY in {time.time() - t0:.1f}s")

    print("[3/4] Polling rider offers and accepting concurrently...")
    assignments = {}  # order_id -> set(rider_id)
    rider_load = {r["id"]: 0 for r in riders}
    rider_tokens = {r["id"]: r["token"] for r in riders}
    assign_lock = threading.Lock()

    deadline = time.time() + 45
    while time.time() < deadline:
        def check_rider(r):
            code, res = http_json("GET", f"{base}/api/riders/{r['id']}/offers",
                                  headers={"Authorization": f"Bearer {r['token']}"})
            if code != 200:
                return 0
            accepted = 0
            for off in res.get("offers", []):
                ac, _ = http_json("POST", f"{base}/api/riders/{r['id']}/offers/{off['offer_id']}/accept",
                                  headers={"Authorization": f"Bearer {r['token']}"})
                if ac == 200:
                    accepted += 1
                    with assign_lock:
                        assignments.setdefault(off["order_id"], set()).add(r["id"])
                        rider_load[r["id"]] += 1
            return accepted

        with ThreadPoolExecutor(max_workers=16) as ex:
            accepted_now = sum(ex.map(check_rider, riders))

        if len(assignments) >= min(ok_count, args.riders * args.capacity):
            break
        if accepted_now == 0:
            time.sleep(0.5)

    stop_evt.set()
    ping_thread.join(timeout=2)

    double_assigned = [oid for oid, rset in assignments.items() if len(rset) > 1]
    over_capacity = [rid for rid, cnt in rider_load.items() if cnt > args.capacity]

    print("[4/4] Verification summary:")
    print(f"    Orders ready:          {ok_count}")
    print(f"    Orders assigned:       {len(assignments)}")
    print(f"    Double-assigned:       {len(double_assigned)}")
    print(f"    Riders over capacity:  {len(over_capacity)}")
    if double_assigned or over_capacity:
        raise SystemExit(1)
    print("    RESULT: PASS (zero double assignment, zero capacity overflow)")


if __name__ == "__main__":
    main()
