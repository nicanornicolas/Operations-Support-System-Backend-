#!/bin/bash

# Build and deploy script for Internet Billing System API
# This script builds the application and prepares it for deployment

echo "Building Internet Billing System API..."

# Clean and package the application
./mvnw clean package -DskipTests

if [ $? -eq 0 ]; then
    echo "Build successful!"
    echo ""
    echo "To deploy to production:"
    echo "1. Copy the JAR file to your server:"
    echo "   scp target/ibs-api-0.0.1-SNAPSHOT.jar user@server:/path/to/deploy/"
    echo ""
    echo "2. Or if using Docker:"
    echo "   docker build -t ibs-api:latest ."
    echo "   docker push ghcr.io/your-repo/internet-billing-systemb:latest"
    echo ""
    echo "3. Restart the service:"
    echo "   docker-compose -f docker-compose.yml up -d --no-deps ibs-api"
    echo ""
    echo "CORS Configuration Applied:"
    echo "- allowCredentials set to false (was true)"
    echo "- This prevents browser security errors with wildcard origins"
    echo "- Safe for JWT-based stateless APIs"
else
    echo "Build failed!"
    exit 1
fi
