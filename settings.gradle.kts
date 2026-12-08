rootProject.name = "ticketrush"

dependencyResolutionManagement {
    repositories { mavenCentral() }
}

// Phase 1 (done): booking-service
// Phase 2+: add payment-service, notification-service, auth-service, api-gateway, ... here
include("services:booking-service")
