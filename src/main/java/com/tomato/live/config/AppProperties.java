package com.tomato.live.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private Jwt jwt = new Jwt();
    private Payment payment = new Payment();
    private Eval eval = new Eval();
    private Redis redis = new Redis();
    private Dispatch dispatch = new Dispatch();
    private Location location = new Location();
    private RateLimit rateLimit = new RateLimit();
    private Llm llm = new Llm();
    private Seed seed = new Seed();

    public Jwt getJwt() { return jwt; }
    public void setJwt(Jwt jwt) { this.jwt = jwt; }
    public Payment getPayment() { return payment; }
    public void setPayment(Payment payment) { this.payment = payment; }
    public Eval getEval() { return eval; }
    public void setEval(Eval eval) { this.eval = eval; }
    public Redis getRedis() { return redis; }
    public void setRedis(Redis redis) { this.redis = redis; }
    public Dispatch getDispatch() { return dispatch; }
    public void setDispatch(Dispatch dispatch) { this.dispatch = dispatch; }
    public Location getLocation() { return location; }
    public void setLocation(Location location) { this.location = location; }
    public RateLimit getRateLimit() { return rateLimit; }
    public void setRateLimit(RateLimit rateLimit) { this.rateLimit = rateLimit; }
    public Llm getLlm() { return llm; }
    public void setLlm(Llm llm) { this.llm = llm; }
    public Seed getSeed() { return seed; }
    public void setSeed(Seed seed) { this.seed = seed; }

    public static class Jwt {
        private String secret;
        private long expirationSeconds = 86400;
        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
        public long getExpirationSeconds() { return expirationSeconds; }
        public void setExpirationSeconds(long expirationSeconds) { this.expirationSeconds = expirationSeconds; }
    }

    public static class Payment {
        private String webhookSecret = "";
        private long webhookToleranceSeconds = 300;
        public String getWebhookSecret() { return webhookSecret; }
        public void setWebhookSecret(String webhookSecret) { this.webhookSecret = webhookSecret; }
        public long getWebhookToleranceSeconds() { return webhookToleranceSeconds; }
        public void setWebhookToleranceSeconds(long webhookToleranceSeconds) { this.webhookToleranceSeconds = webhookToleranceSeconds; }
    }

    public static class Eval {
        private boolean enabled = false;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    public static class Redis {
        private boolean enabled = false;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    public static class Dispatch {
        private double radiusKm = 5.0;
        private long offerTimeoutSeconds = 30;
        private int maxAttempts = 5;
        private int workers = 4;
        private int queueCapacity = 10000;
        private boolean batchingEnabled = true;
        private double batchingPickupRadiusKm = 1.5;
        private double batchingDropoffRadiusKm = 3.0;
        private double avgSpeedKmh = 22.0;
        private int prepBufferMinutes = 4;

        public double getRadiusKm() { return radiusKm; }
        public void setRadiusKm(double radiusKm) { this.radiusKm = radiusKm; }
        public long getOfferTimeoutSeconds() { return offerTimeoutSeconds; }
        public void setOfferTimeoutSeconds(long offerTimeoutSeconds) { this.offerTimeoutSeconds = offerTimeoutSeconds; }
        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
        public int getWorkers() { return workers; }
        public void setWorkers(int workers) { this.workers = workers; }
        public int getQueueCapacity() { return queueCapacity; }
        public void setQueueCapacity(int queueCapacity) { this.queueCapacity = queueCapacity; }
        public boolean isBatchingEnabled() { return batchingEnabled; }
        public void setBatchingEnabled(boolean batchingEnabled) { this.batchingEnabled = batchingEnabled; }
        public double getBatchingPickupRadiusKm() { return batchingPickupRadiusKm; }
        public void setBatchingPickupRadiusKm(double batchingPickupRadiusKm) { this.batchingPickupRadiusKm = batchingPickupRadiusKm; }
        public double getBatchingDropoffRadiusKm() { return batchingDropoffRadiusKm; }
        public void setBatchingDropoffRadiusKm(double batchingDropoffRadiusKm) { this.batchingDropoffRadiusKm = batchingDropoffRadiusKm; }
        public double getAvgSpeedKmh() { return avgSpeedKmh; }
        public void setAvgSpeedKmh(double avgSpeedKmh) { this.avgSpeedKmh = avgSpeedKmh; }
        public int getPrepBufferMinutes() { return prepBufferMinutes; }
        public void setPrepBufferMinutes(int prepBufferMinutes) { this.prepBufferMinutes = prepBufferMinutes; }
    }

    public static class Location {
        private long offlineThresholdSeconds = 60;
        private double gridCellDegrees = 0.02;
        public long getOfflineThresholdSeconds() { return offlineThresholdSeconds; }
        public void setOfflineThresholdSeconds(long offlineThresholdSeconds) { this.offlineThresholdSeconds = offlineThresholdSeconds; }
        public double getGridCellDegrees() { return gridCellDegrees; }
        public void setGridCellDegrees(double gridCellDegrees) { this.gridCellDegrees = gridCellDegrees; }
    }

    public static class RateLimit {
        private boolean enabled = true;
        private int defaultRpm = 300;
        private int locationRpm = 600;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public int getDefaultRpm() { return defaultRpm; }
        public void setDefaultRpm(int defaultRpm) { this.defaultRpm = defaultRpm; }
        public int getLocationRpm() { return locationRpm; }
        public void setLocationRpm(int locationRpm) { this.locationRpm = locationRpm; }
    }

    public static class Llm {
        private String apiKey = "";
        private String baseUrl = "https://api.openai.com/v1";
        private String model = "gpt-4o-mini";
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public boolean isConfigured() { return apiKey != null && !apiKey.isBlank(); }
    }

    public static class Seed {
        private boolean demoUsers = true;
        public boolean isDemoUsers() { return demoUsers; }
        public void setDemoUsers(boolean demoUsers) { this.demoUsers = demoUsers; }
    }
}
