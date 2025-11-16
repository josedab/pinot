# Security Configuration Examples

This document provides complete configuration examples for various deployment scenarios.

## Example 1: Development Environment

Minimal security for local development:

```properties
# development.properties

# Disable security for local testing
pinot.security.insecure.mode=true

# Basic configuration
pinot.broker.auth.enabled=false
pinot.broker.tls.enabled=false
pinot.audit.enabled=false
```

## Example 2: Production with Basic Auth

Production deployment with Basic Authentication and file-based secrets:

```properties
# production-basic.properties

# Security enabled (default)
pinot.security.insecure.mode=false

# Authentication
pinot.broker.auth.enabled=true
pinot.broker.auth.provider.class=org.apache.pinot.core.auth.BasicAuthProvider

# Secret management
pinot.security.secret.provider.class=org.apache.pinot.common.security.FileSecretProvider
pinot.security.secret.file.path=/etc/pinot/secrets.properties
pinot.security.secret.file.cache.ttl.sec=300

# TLS
pinot.broker.tls.enabled=true
pinot.broker.tls.keystore.path=/etc/pinot/certs/keystore.jks
pinot.broker.tls.keystore.password=secret:tls/keystore-password
pinot.broker.tls.truststore.path=/etc/pinot/certs/truststore.jks
pinot.broker.tls.truststore.password=secret:tls/truststore-password

# Audit logging
pinot.audit.enabled=true
pinot.audit.sink.class=org.apache.pinot.common.security.FileAuditSink
pinot.audit.file.path=/var/log/pinot/audit.log

# Database connection (using secret)
pinot.broker.database.password=secret:database/password
```

Secrets file (`/etc/pinot/secrets.properties`):

```properties
tls/keystore-password=ks-secure-pass-123
tls/truststore-password=ts-secure-pass-456
database/password=db-secure-pass-789
```

## Example 3: Production with OAuth2

Enterprise deployment with OAuth2 (Okta):

```properties
# production-oauth2.properties

# Security enabled
pinot.security.insecure.mode=false

# OAuth2 Authentication
pinot.broker.auth.enabled=true
pinot.broker.auth.provider.class=org.apache.pinot.common.auth.OAuth2AuthProvider

# Okta OAuth2 configuration
pinot.auth.oauth2.token.endpoint=https://your-domain.okta.com/oauth2/default/v1/token
pinot.auth.oauth2.client.id=pinot-client-id
pinot.auth.oauth2.client.secret=secret:oauth/client-secret
pinot.auth.oauth2.scope=pinot:read pinot:write

# Vault secret management
pinot.security.secret.provider.class=org.apache.pinot.common.security.VaultSecretProvider
pinot.security.secret.vault.address=https://vault.example.com:8200
pinot.security.secret.vault.token=${VAULT_TOKEN}
pinot.security.secret.vault.namespace=pinot/prod
pinot.security.secret.vault.cache.ttl.sec=300

# TLS
pinot.broker.tls.enabled=true
pinot.broker.tls.keystore.path=/etc/pinot/certs/keystore.jks
pinot.broker.tls.keystore.password=secret:tls/keystore-password

# Kafka audit logging (centralized)
pinot.audit.enabled=true
pinot.audit.sink.class=org.apache.pinot.common.security.KafkaAuditSink
pinot.audit.kafka.topic=pinot-audit-events
pinot.audit.kafka.bootstrap.servers=kafka1.example.com:9092,kafka2.example.com:9092
```

## Example 4: Production with JWT

Deployment with JWT validation (Auth0):

```properties
# production-jwt.properties

# Security enabled
pinot.security.insecure.mode=false

# JWT Authentication
pinot.broker.auth.enabled=true
pinot.broker.auth.provider.class=org.apache.pinot.common.auth.JWTAuthProvider

# Auth0 JWT configuration
pinot.auth.jwt.issuer=https://your-domain.auth0.com/
pinot.auth.jwt.audience=https://api.your-domain.com
pinot.auth.jwt.jwks.url=https://your-domain.auth0.com/.well-known/jwks.json

# For client mode (optional)
pinot.auth.jwt.token=${JWT_TOKEN}

# AWS Secrets Manager
pinot.security.secret.provider.class=org.apache.pinot.common.security.AWSSecretsManagerProvider
pinot.security.secret.aws.region=us-east-1
pinot.security.secret.aws.cache.ttl.sec=300

# TLS with AWS KMS
pinot.broker.tls.enabled=true
pinot.broker.tls.keystore.path=/etc/pinot/certs/keystore.jks
pinot.broker.tls.keystore.password=secret:tls/keystore-password

# Audit logging to both file and Kafka
pinot.audit.enabled=true
pinot.audit.sink.class=org.apache.pinot.common.security.FileAuditSink
pinot.audit.file.path=/var/log/pinot/audit.log
```

## Example 5: Kubernetes Deployment

Kubernetes deployment with secrets:

```yaml
# pinot-configmap.yaml
apiVersion: v1
kind: ConfigMap
metadata:
  name: pinot-config
  namespace: pinot
data:
  broker.properties: |
    pinot.security.insecure.mode=false

    # OAuth2 with Kubernetes secrets
    pinot.broker.auth.enabled=true
    pinot.broker.auth.provider.class=org.apache.pinot.common.auth.OAuth2AuthProvider
    pinot.auth.oauth2.token.endpoint=https://auth.example.com/oauth/token
    pinot.auth.oauth2.client.id=${OAUTH_CLIENT_ID}
    pinot.auth.oauth2.client.secret=${OAUTH_CLIENT_SECRET}

    # File-based secrets (mounted from Kubernetes secret)
    pinot.security.secret.provider.class=org.apache.pinot.common.security.FileSecretProvider
    pinot.security.secret.file.path=/etc/pinot/secrets/secrets.properties

    # TLS
    pinot.broker.tls.enabled=true
    pinot.broker.tls.keystore.path=/etc/pinot/certs/keystore.jks
    pinot.broker.tls.keystore.password=secret:tls/keystore-password

    # Audit logging
    pinot.audit.enabled=true
    pinot.audit.sink.class=org.apache.pinot.common.security.KafkaAuditSink
    pinot.audit.kafka.topic=pinot-audit
    pinot.audit.kafka.bootstrap.servers=kafka-headless:9092

---
# pinot-secret.yaml
apiVersion: v1
kind: Secret
metadata:
  name: pinot-secrets
  namespace: pinot
type: Opaque
stringData:
  secrets.properties: |
    tls/keystore-password=changeit
    database/password=db-password
    oauth/client-secret=oauth-secret

---
# pinot-deployment.yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: pinot-broker
  namespace: pinot
spec:
  replicas: 3
  selector:
    matchLabels:
      app: pinot-broker
  template:
    metadata:
      labels:
        app: pinot-broker
    spec:
      containers:
      - name: broker
        image: apachepinot/pinot:latest
        env:
        - name: OAUTH_CLIENT_ID
          valueFrom:
            secretKeyRef:
              name: oauth-credentials
              key: client-id
        - name: OAUTH_CLIENT_SECRET
          valueFrom:
            secretKeyRef:
              name: oauth-credentials
              key: client-secret
        volumeMounts:
        - name: config
          mountPath: /etc/pinot/config
        - name: secrets
          mountPath: /etc/pinot/secrets
          readOnly: true
        - name: certs
          mountPath: /etc/pinot/certs
          readOnly: true
      volumes:
      - name: config
        configMap:
          name: pinot-config
      - name: secrets
        secret:
          secretName: pinot-secrets
      - name: certs
        secret:
          secretName: pinot-tls-certs
```

## Example 6: Multi-Region with Vault

Multi-region deployment with HashiCorp Vault:

```properties
# production-multi-region.properties

# Security enabled
pinot.security.insecure.mode=false

# Regional OAuth2
pinot.broker.auth.enabled=true
pinot.broker.auth.provider.class=org.apache.pinot.common.auth.OAuth2AuthProvider
pinot.auth.oauth2.token.endpoint=${REGION_OAUTH_ENDPOINT}
pinot.auth.oauth2.client.id=pinot-${REGION}
pinot.auth.oauth2.client.secret=secret:oauth/${REGION}/client-secret

# HashiCorp Vault (per region)
pinot.security.secret.provider.class=org.apache.pinot.common.security.VaultSecretProvider
pinot.security.secret.vault.address=${VAULT_ADDR}
pinot.security.secret.vault.token=${VAULT_TOKEN}
pinot.security.secret.vault.namespace=pinot/${REGION}

# TLS with auto-rotation
pinot.broker.tls.enabled=true
pinot.broker.tls.keystore.path=/etc/pinot/certs/${REGION}/keystore.jks
pinot.broker.tls.keystore.password=secret:tls/${REGION}/keystore-password

# Centralized audit logging
pinot.audit.enabled=true
pinot.audit.sink.class=org.apache.pinot.common.security.KafkaAuditSink
pinot.audit.kafka.topic=pinot-audit-${REGION}
pinot.audit.kafka.bootstrap.servers=${KAFKA_BROKERS}
```

## Example 7: Compliance-Ready Configuration

Configuration for SOC2/HIPAA/PCI-DSS compliance:

```properties
# production-compliance.properties

# Security enabled (required)
pinot.security.insecure.mode=false

# Strong authentication (required)
pinot.broker.auth.enabled=true
pinot.broker.auth.provider.class=org.apache.pinot.common.auth.OAuth2AuthProvider
pinot.auth.oauth2.token.endpoint=https://auth.example.com/oauth/token
pinot.auth.oauth2.client.id=pinot-prod
pinot.auth.oauth2.client.secret=secret:oauth/client-secret

# Enterprise secret management (required)
pinot.security.secret.provider.class=org.apache.pinot.common.security.VaultSecretProvider
pinot.security.secret.vault.address=https://vault.example.com:8200
pinot.security.secret.vault.token=${VAULT_TOKEN}
pinot.security.secret.vault.namespace=pinot/prod

# TLS 1.3 (required)
pinot.broker.tls.enabled=true
pinot.broker.tls.protocol=TLSv1.3
pinot.broker.tls.keystore.path=/etc/pinot/certs/keystore.jks
pinot.broker.tls.keystore.password=secret:tls/keystore-password
pinot.broker.tls.truststore.path=/etc/pinot/certs/truststore.jks
pinot.broker.tls.truststore.password=secret:tls/truststore-password

# Comprehensive audit logging (required)
pinot.audit.enabled=true
pinot.audit.sink.class=org.apache.pinot.common.security.KafkaAuditSink
pinot.audit.kafka.topic=pinot-audit-compliance
pinot.audit.kafka.bootstrap.servers=kafka1:9092,kafka2:9092,kafka3:9092

# Additional security settings
pinot.broker.query.timeout.ms=30000
pinot.broker.max.query.length=1000000
pinot.broker.rate.limit.enabled=true
pinot.broker.rate.limit.qps=1000
```

## Testing Your Configuration

### Verify Secret Resolution

```bash
# Test secret provider
curl -X GET http://localhost:8099/debug/config \
  -H "Authorization: Bearer ${TOKEN}" | \
  grep -i "password\|secret\|token"

# Should show "secret:*" not plaintext values
```

### Verify Authentication

```bash
# Test without auth (should fail)
curl -X GET http://localhost:8099/tables

# Test with OAuth2 token
TOKEN=$(curl -X POST https://auth.example.com/oauth/token \
  -d "grant_type=client_credentials" \
  -d "client_id=pinot-client" \
  -d "client_secret=secret" | jq -r '.access_token')

curl -X GET http://localhost:8099/tables \
  -H "Authorization: Bearer ${TOKEN}"
```

### Verify TLS

```bash
# Check TLS version
openssl s_client -connect localhost:8099 -tls1_3

# Verify certificate
openssl s_client -connect localhost:8099 -showcerts
```

### Verify Audit Logging

```bash
# Check audit log file
tail -f /var/log/pinot/audit.log

# Should show JSON events like:
# {"type":"QUERY_EXECUTE","timestamp":...}
```
