package com.tomato.live.auth;

public record AuthenticatedUser(String id, String email, Role role) {

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }

    public boolean isCustomer() {
        return role == Role.CUSTOMER;
    }

    public boolean isRestaurant() {
        return role == Role.RESTAURANT;
    }

    public boolean isRider() {
        return role == Role.RIDER;
    }
}
