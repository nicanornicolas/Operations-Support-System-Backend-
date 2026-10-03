# Internet Billing System (IBS)

[![Java](https://img.shields.io/badge/Java-17-blue.svg)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.11-green.svg)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-blue.svg)](https://www.postgresql.org/)
[![Docker](https://img.shields.io/badge/Docker-Ready-blue.svg)](https://www.docker.com/)
[![License](https://img.shields.io/badge/License-Proprietary-red.svg)]()

A full-featured ISP billing and network management platform with RADIUS AAA, WireGuard VPN, M-Pesa integration, and comprehensive device monitoring.

> **NOC / user-story regression analysis (2026-09-04):** see
> **[`NOC_USER_STORY_REGRESSION_ANALYSIS.md`](./NOC_USER_STORY_REGRESSION_ANALYSIS.md)** for the consolidated
> role-routing matrix, end-to-end user-story verification, and flagged gaps (hotspot public-exposure C,
> captive-portal polling gap D, superseded `payments/status/{checkoutRequestId}` D2, and frontend contract
> gaps R-06..R-19).

---

##  Table of Contents

- [Overview](#-overview)
- [Features](#-features)
- [Architecture](#-architecture)
- [Quick Start](#-quick-start)
- [Deployment Guide](#-deployment-guide)
- [Configuration](#-configuration)
- [API Documentation](#-api-documentation)
- [Troubleshooting](#-troubleshooting)
- [Documentation](#-documentation)
- [Contributing](#-contributing)
- [License](#-license)

---

## Overview

The Internet Billing System (IBS) is a comprehensive solution for Internet Service Providers (ISPs) to manage:

- **Customer Billing**: Subscription management, payment processing, invoice generation
- **Network Access Control**: RADIUS authentication (PPPoE and Hotspot), session management
- **Device Management**: MikroTik router monitoring, WireGuard VPN tunnels, automated discovery
- **Payment Integration**: M-Pesa STK Push, automated payment reconciliation
- **Support System**: Ticket management with SLA tracking
- **Analytics**: Payment analytics, profit & loss reporting

---

##  Features

###  Authentication & Authorization
- JWT-based authentication with role-based access control
- OTP-based password reset
- Audit logging for all critical actions

###  Customer Management
- PPPoE account management
- Hotspot voucher generation
- Subscription lifecycle management
- Automated expiry handling

### 🌐 RADIUS AAA
- FreeRADIUS integration for PPPoE and Hotspot
- BCrypt password validation via REST API
- Concurrent session limits
- Dynamic rate-limiting (MikroTik-Rate-Limit attribute)

### 🔒 Secure VPN Tunnels
- WireGuard VPN between server and MikroTik routers
- Automated peer registration
- Tunnel IP allocation
- Secure RADIUS communication over VPN

### 💰 Payment Integration
- M-Pesa STK Push integration
- Automated payment callbacks
- Payment reconciliation
- SMS notifications for payments

### 📊 Analytics & Reporting
- Payment summary and trends
- Profit & loss statements
- Customer analytics
- Expense tracking

### 🎫 Support Ticket System
- Ticket creation and assignment
- SLA tracking and escalation
- Internal comments
- Ticket metrics dashboard

---

## 🏗️ Architecture

### System Architecture Diagram

```
┌─────────────────────────────────────────────────────────────────────┐
│                         Ubuntu Server (Host)                        │
│                                                                     │
│  ┌────────────────────────────────────────────────────────────┐    │
│  │              WireGuard VPN (Host Network)                  │    │
│  │              - wg0 interface on host                        │    │
│  │              - Encrypted tunnel to MikroTik                │    │
│  └────────────────────────────────────────────────────────────┘    │
│                                                                     │
│  ┌────────────────────────────────────────────────────────────┐    │
│  │              IBS API (Host Network :8381)                  │    │
│  │              - Spring Boot application                       │    │
│  │              - Direct wg0 access                           │    │
│  │              - Connects to DB via localhost:5433           │    │
│  └────────────────────────────────────────────────────────────┘    │
│                            │                                      │
│                            ▼                                      │
│  ┌────────────────────────────────────────────────────────────┐    │
│  │         Docker Bridge Network (172.17.0.0/16)             │    │
│  │                                                            │    │
│  │  ┌──────────────┐  ┌──────────────┐  ┌───────────┐   │    │
│  │  │     db        │  │    radius     │  │   nginx    │   │    │
│  │  │  :5432→5433 │  │ :1812/:1813  │  │  :30→80   │   │    │
│  │  │  PostgreSQL   │  │  FreeRADIUS  │  │  Reverse   │   │    │
│  │  │               │  │               │  │   Proxy    │   │    │
│  │  └──────────────┘  └──────────────┘  └───────────┘   │    │
│  └────────────────────────────────────────────────────────────┘    │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘
                              │
                              ▼
┌─────────────────────────────────────────────────────────────────────┐
│                    MikroTik Routers (NAS)                          │
│  - PPPoE Server                                                   │
│  - Hotspot Gateway                                                │
│  - RADIUS Client                                                  │
│  - WireGuard Peer                                                 │
└─────────────────────────────────────────────────────────────────────┘
```

### Technology Stack

| Component | Technology | Version |
|-----------|-------------|---------|
| **Backend Framework** | Spring Boot | 3.5.11 |
| **Java Version** | OpenJDK | 17 |
| **Database** | PostgreSQL | 16-alpine |
| **ORM** | Spring Data JPA (Hibernate) | - |
| **Database Migrations** | Flyway | 10.21.0 |
| **Security** | Spring Security 6, JWT (JJWT) | 0.11.5 |
| **RADIUS Server** | FreeRADIUS | latest |
| **VPN** | WireGuard | - |
| **Payment Gateway** | M-Pesa Daraja API | - |
| **SMS Gateway** | Africa's Talking | - |
| **Container Runtime** | Docker + Docker Compose | 3.8 |
| **Reverse Proxy** | Nginx | alpine |

---

##  Quick Start

### Prerequisites

- Ubuntu Server 20.04+ (or any Linux distribution)
- Docker 24.0+
- Docker Compose 2.20+
- WireGuard kernel module (`sudo modprobe wireguard`)
- IP forwarding enabled (`net.ipv4.ip_forward=1`)

### 1. Clone the Repository

```bash
git clone https://github.com/your-org/internet-billing-system.git
cd internet-billing-system
```

### 2. Configure Environment Variables

```bash
cp .env.example .env
nano .env  # Edit with your values
```

**Critical variables to configure**:
- `DB_PASSWORD` - Strong PostgreSQL password
- `JWT_SECRET` - Strong JWT secret (min 32 chars)
- `ENCRYPTION_SECRET_KEY` - 16-character AES key
- `WIREGUARD_SERVER_PUBLIC_IP` - Your server's public IP
- `WIREGUARD_SERVER_PUBLIC_KEY` - Generate with `wg genkey`
- `MPESA_CONSUMER_KEY` - M-Pesa Daraja API key
- `MPESA_CONSUMER_SECRET` - M-Pesa Daraja API secret
- `MIKROTIK_ENCRYPTION_KEY` - 32-character key for MikroTik credentials

### 3. Initialize WireGuard

```bash
cd wireguard/config
wg genkey | tee server_private_key | wg pubkey > server_public_key
```

### 4. Deploy with Docker Compose

```bash
docker-compose up -d --build
```

### 5. Verify Deployment

```bash
# Check all services are running
docker-compose ps

# Check API health
curl http://localhost:30/actuator/health

# Check WireGuard interface
ip addr show wg0
```

---

## 📦 Deployment Guide

### Production Deployment Checklist

#### Pre-Deployment
- [ ] Configure `.env` with production values
- [ ] Generate strong JWT secret and encryption keys
- [ ] Create Flyway migration for RADIUS tables (see [RADIUS_SETUP_AND_ARCHITECTURE.md](RADIUS_SETUP_AND_ARCHITECTURE.md))
- [ ] Add database indexes (see [SYSTEM_AUDIT_REPORT.md](SYSTEM_AUDIT_REPORT.md))
- [ ] Configure SSL certificates for Nginx
- [ ] Set up automated backups for PostgreSQL
- [ ] Configure log rotation

#### Deployment Steps

1. **Backup existing data** (if upgrading):
   ```bash
   docker exec ibs-postgres pg_dump -U ibsuser ibsdb > backup_$(date +%Y%m%d).sql
   ```

2. **Stop existing containers**:
   ```bash
   docker-compose down
   ```

3. **Build and deploy**:
   ```bash
   docker-compose up -d --build
   ```

4. **Run database migrations**:
   ```bash
   docker exec ibs-api java -jar app.jar --spring.flyway.enabled=true
   ```

5. **Verify services**:
   ```bash
   docker-compose ps
   docker-compose logs -f ibs-api
   ```

#### Post-Deployment
- [ ] Monitor logs for errors
- [ ] Test WireGuard tunnel establishment
- [ ] Test RADIUS authentication (hotspot and PPPoE)
- [ ] Test M-Pesa STK Push
- [ ] Verify scheduler execution
- [ ] Configure monitoring alerts

### Scaling Considerations

For high-load deployments (>1000 concurrent users):

1. **Database**:
   - Increase connection pool size (`spring.datasource.hikari.maximum-pool-size`)
   - Enable PostgreSQL connection pooling (PgBouncer)
   - Implement database read replicas

2. **Application**:
   - Run multiple API instances behind Nginx load balancer
   - Enable Spring Cache for frequently accessed data
   - Implement Redis for session caching

3. **RADIUS**:
   - Deploy multiple FreeRADIUS servers
   - Enable FreeRADIUS connection pooling
   - Consider RadSec (TLS-encrypted RADIUS)

---

## ⚙️ Configuration

### Environment Variables

See [.env](.env) file for complete list of environment variables.

**Critical Configurations**:

| Variable | Description | Default |
|----------|-------------|---------|
| `SPRING_PROFILES_ACTIVE` | Spring profile | `prod` |
| `DB_USERNAME` | PostgreSQL username | `ibsuser` |
| `DB_PASSWORD` | PostgreSQL password | `ibspass` |
| `JWT_SECRET` | JWT signing secret | (required) |
| `JWT_EXPIRATION_MS` | Access-token TTL in ms (8 hours) | `28800000` |
| `WIREGUARD_MOCK` | Enable WireGuard mock mode | `false` |
| `MPESA_CONSUMER_KEY` | M-Pesa API key | (required) |
| `RADIUS_SHARED_SECRET` | RADIUS shared secret (FreeRADIUS and the API, via `RADIUS_NAS_SECRET`) | (required, generate with `openssl rand -hex 24`) |

### Application Properties

Key configurations in `src/main/resources/application.properties`:

```properties
# Database
spring.datasource.url=jdbc:postgresql://localhost:5433/ibsdb

# JWT
# Authoritative value comes from the JWT_EXPIRATION_MS env var (docker-compose/.env).
# The 8h default applies only to a bare `mvn spring-boot:run` with no env set.
jwt.expiration-ms=${JWT_EXPIRATION_MS:28800000}

# WireGuard
wireguard.mock=${WIREGUARD_MOCK:false}
wireguard.tunnel.base-ip=${WIREGUARD_TUNNEL_BASE_IP:10.8.0.0/16}

# RADIUS
hotspot.radius.only=true

# MikroTik
mikrotik.connection.timeout=10000  # 10 seconds
```

### RADIUS Configuration

Configure FreeRADIUS in `radius/clients.conf`:

```
client mikrotik_vpn {
    ipaddr = 10.8.0.0/16  # WireGuard subnet
    secret = ${env:RADIUS_CLIENT_SECRET}
}
```

### Nginx Configuration

Reverse proxy configuration in `nginx/nginx.conf`:

```nginx
server {
    listen 80 default_server;
    server_name _;

    location / {
        proxy_pass http://172.17.0.1:8381;  # Docker bridge gateway
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    }
}
```

---

## 📚 API Documentation

### Authentication

All API endpoints (except public ones) require JWT authentication.

**Login**:
```bash
POST /api/v1/auth/userlogin
Content-Type: application/json

{
  "username": "admin",
  "password": "password"
}
```

**Response**:
```json
{
  "token": "eyJhbGciOiJIUzI1NiJ9...",
  "username": "admin",
  "role": "SYSADMIN"
}
```

### Key API Endpoints

#### Authentication (`/api/v1/auth`)
- `POST /userlogin` - User login
- `POST /forgot-password` - Request OTP
- `POST /reset-password` - Reset password with OTP

#### Customer Management (`/api/v1/customers`)
- `POST /` - Create PPPoE customer
- `GET /` - Get all customers (paginated)
- `PATCH /{idxno}/renew` - Renew subscription
- `PATCH /{idxno}/change-password` - Change PPPoE password

#### PPPoE Management (`/api/v1/pppoe`)
- `POST /packages` - Create PPPoE package
- `POST /accounts` - Create PPPoE account
- `POST /subscriptions/activate` - Activate subscription
- `POST /payments/stk-push` - Initiate M-Pesa payment
- `POST /radius/auth` - RADIUS authentication endpoint

#### Hotspot Management (`/api/v1/hotspot`)
- `POST /initiate` - Initiate hotspot payment
- `POST /vouchers/create` - Create hotspot vouchers
- `GET /sessions/active` - Get active sessions
- `POST /sessions/{sessionId}/disconnect` - Disconnect session

#### Network Devices (`/api/v1/network-devices`)
- `POST /` - Add network device
- `GET /health-summary` - Device health dashboard
- `POST /wireguard/register` - Register WireGuard peer

#### Analytics (`/api/v1/analytics`)
- `GET /payments/summary` - Payment summary
- `GET /profit-and-loss` - Profit & loss statement

### Swagger UI

Access interactive API documentation at:
```
http://your-server:30/swagger-ui.html
```

---

## 🔧 Troubleshooting

### Common Issues

#### 1. WireGuard Tunnel Not Establishing

**Symptoms**:
- MikroTik cannot connect to server
- `ip addr show wg0` shows no interface

**Solution**:
```bash
# Check WireGuard container logs
docker logs ibs-wireguard

# Verify kernel module
lsmod | grep wireguard

# Check firewall rules
sudo ufw status
sudo ufw allow 51820/udp
```

#### 2. RADIUS Authentication Failing

**Symptoms**:
- PPPoE users cannot connect
- Hotspot vouchers not working

**Solution**:
```bash
# Check FreeRADIUS logs
docker logs ibs-radius

# Test RADIUS authentication manually
docker exec ibs-api radtest username password localhost:1812 0 ibsradius2024secret

# Verify database connectivity
docker exec ibs-postgres psql -U ibsuser -d ibsdb -c "SELECT * FROM radcheck;"
```

#### 3. Database Connection Failed

**Symptoms**:
- API fails to start
- `Connection refused` errors in logs

**Solution**:
```bash
# Check if PostgreSQL is running
docker ps | grep postgres

# Verify port mapping
docker exec ibs-api nc -zv localhost 5433

# Check database logs
docker logs ibs-postgres
```

#### 4. Nginx 502 Bad Gateway

**Symptoms**:
- API requests through Nginx fail
- `502 Bad Gateway` error

**Solution**:
```bash
# Check if API is running
curl http://localhost:8381/actuator/health

# Verify Nginx configuration
docker exec ibs-nginx nginx -t

# Check Nginx logs
docker logs ibs-nginx
```

#### 5. M-Pesa Payment Not Working

**Symptoms**:
- STK Push not sent
- Payment callback not received

**Solution**:
```bash
# Check M-Pesa credentials
echo $MPESA_CONSUMER_KEY

# Verify callback URL is accessible
curl https://your-domain.com/api/v1/pppoe/payments/callback

# Check application logs
docker logs ibs-api | grep Mpesa
```

### Log Locations

| Service | Log Command |
|---------|--------------|
| API | `docker logs ibs-api -f` |
| PostgreSQL | `docker logs ibs-postgres -f` |
| FreeRADIUS | `docker logs ibs-radius -f` |
| WireGuard | `docker logs ibs-wireguard -f` |
| Nginx | `docker logs ibs-nginx -f` |

### Debug Mode

Enable debug logging by setting in `application.properties`:
```properties
logging.level.com.ikonex.ibs_api=DEBUG
```

---

## 📖 Documentation

### Additional Documentation

- [RADIUS Setup and Architecture](RADIUS_SETUP_AND_ARCHITECTURE.md) - Comprehensive guide for RADIUS integration
- [System Audit Report](SYSTEM_AUDIT_REPORT.md) - Complete system analysis and recommendations
- [MikroTik Hotspot Guide](src/main/resources/commands-mikrotik/mikrotik_hotspot_guide.md) - MikroTik configuration guide

### API Documentation

- **Swagger UI**: `http://your-server:30/swagger-ui.html`
- **OpenAPI Spec**: `http://your-server:30/v3/api-docs`

---

## 🤝 Contributing

### Development Setup

1. **Prerequisites**:
   - Java 17
   - Maven 3.9+
   - PostgreSQL 16+
   - Docker (for running dependencies)

2. **Local Development**:
   ```bash
   # Clone repository
   git clone https://github.com/your-org/internet-billing-system.git
   cd internet-billing-system
   
   # Install dependencies
   mvn clean install
   
   # Run application
   mvn spring-boot:run
   ```

3. **Running Tests**:
   ```bash
   mvn test
   ```

### Code Style

- Follow Google Java Style Guide
- Use Lombok to reduce boilerplate
- Write unit tests for all new features
- Document all public APIs with Javadoc

### Pull Request Process

1. Create feature branch (`git checkout -b feature/AmazingFeature`)
2. Commit changes (`git commit -m 'Add some AmazingFeature'`)
3. Push to branch (`git push origin feature/AmazingFeature`)
4. Open Pull Request

---

## 📄 License

This project is proprietary software. All rights reserved.

---

## 📞 Support

### Contact Information

- **Email**: support@your-isp.com
- **Issue Tracker**: https://github.com/your-org/internet-billing-system/issues

### Frequently Asked Questions (FAQ)

**Q: Can I use this system without WireGuard?**
A: Yes, but RADIUS communication will be unencrypted. Set `wireguard.mock=true` for development.

**Q: How do I add support for other payment providers?**
A: Implement the `PaymentService` interface and configure in `application.properties`.

**Q: Can I run multiple instances of the API for high availability?**
A: Yes, but ensure database connections are properly pooled and schedulers are configured to run on only one instance.

---

## 🙏 Acknowledgments

- Spring Boot team for the excellent framework
- FreeRADIUS project for the RADIUS server
- WireGuard project for the secure VPN solution
- MikroTik for the RouterOS API

---

**Last Updated**: July 16, 2026  
**Version**: 1.0.0  
**Maintainers**: IBS Development Team
