# RFC-0002: Enhanced Security Framework

**Status:** Draft
**Author:** AI Code Analysis System
**Created:** 2025-01-16
**Based on Commit:** `80062305e3adc0f822123fcc2e52e680be1f336d`

## Summary

This RFC proposes comprehensive security enhancements to Apache Pinot, addressing critical gaps identified in the current implementation. The proposal includes integration with external secret management systems, modern authentication protocols (OAuth2/OIDC), enhanced SQL injection prevention, secure-by-default configuration, and comprehensive audit logging. These changes will make Pinot production-ready for security-sensitive environments and compliance requirements (SOC2, HIPAA, PCI-DSS).

## Motivation

### Current Security Gaps

Through security analysis of the codebase, several critical gaps were identified:

1. **Plaintext Secrets in Configuration**
   - Passwords, tokens, and TLS passwords stored as plain strings
   - No integration with HashiCorp Vault, AWS Secrets Manager, or similar systems
   - Static `_bcryptPassword` variable found ([`BcryptUtils.java:28`](https://github.com/apache/pinot/blob/80062305e3adc0f822123fcc2e52e680be1f336d/pinot-common/src/main/java/org/apache/pinot/common/utils/BcryptUtils.java))

2. **Limited SQL Injection Prevention**
   - `ParserUtils.sanitizeSql()` only removes trailing whitespace
   - PreparedStatement implementation uses string concatenation
   - No parameterized query support at Calcite level

3. **No Modern Authentication**
   - No built-in OAuth2/JWT support
   - Only basic auth and static tokens available
   - No token refresh mechanisms

4. **Default Insecure Configuration**
   - `NullAuthProvider` is default (allows all access)
   - No TLS enabled by default
   - No rate limiting at authentication layer

5. **Limited Audit Logging**
   - Audit logger exists but coverage unclear
   - No failed login tracking
   - No authorization decision logging

### Compliance Requirements

Many organizations require:
- **SOC2:** Encryption at rest/transit, access logging, secret rotation
- **HIPAA:** PHI protection, audit trails, access controls
- **PCI-DSS:** Strong authentication, encryption, activity monitoring
- **GDPR:** Data encryption, access logs, right to erasure

## Detailed Design

### 1. Secret Management Integration

**Interface for Secret Providers:**

```java
@InterfaceAudience.Public
@InterfaceStability.Evolving
public interface SecretProvider {

  /**
   * Initialize the provider with configuration
   */
  void init(PinotConfiguration config);

  /**
   * Retrieve secret by key
   * @param secretKey Key/path to secret
   * @return Secret value (password, token, etc.)
   */
  String getSecret(String secretKey) throws SecretException;

  /**
   * Retrieve secret with caching (TTL-based)
   */
  String getSecretCached(String secretKey, long ttlMs) throws SecretException;

  /**
   * Subscribe to secret rotation notifications
   */
  void subscribeToRotation(String secretKey, SecretRotationCallback callback);

  /**
   * Close resources
   */
  void close();
}

@FunctionalInterface
public interface SecretRotationCallback {
  void onSecretRotated(String secretKey, String newValue);
}
```

**Implementations:**

**HashiCorp Vault:**
```java
public class VaultSecretProvider implements SecretProvider {
  private VaultClient _client;
  private final LoadingCache<String, String> _cache;

  @Override
  public void init(PinotConfiguration config) {
    String vaultAddr = config.getProperty("vault.address");
    String vaultToken = config.getProperty("vault.token");
    String vaultNamespace = config.getProperty("vault.namespace");

    _client = VaultClient.builder()
        .address(vaultAddr)
        .token(vaultToken)
        .namespace(vaultNamespace)
        .build();

    int cacheTtlSec = config.getProperty("vault.cache.ttl.sec", 300);
    _cache = CacheBuilder.newBuilder()
        .expireAfterWrite(cacheTtlSec, TimeUnit.SECONDS)
        .build(new CacheLoader<String, String>() {
          @Override
          public String load(String key) throws SecretException {
            return fetchSecret(key);
          }
        });
  }

  @Override
  public String getSecret(String secretKey) throws SecretException {
    try {
      VaultResponse response = _client.read(secretKey);
      return response.getData().get("value");
    } catch (VaultException e) {
      throw new SecretException("Failed to fetch secret: " + secretKey, e);
    }
  }

  @Override
  public String getSecretCached(String secretKey, long ttlMs) {
    return _cache.getUnchecked(secretKey);
  }

  @Override
  public void subscribeToRotation(String secretKey, SecretRotationCallback callback) {
    // Poll Vault for lease expiration, trigger callback on rotation
    ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    executor.scheduleAtFixedRate(() -> {
      try {
        String newValue = getSecret(secretKey);
        callback.onSecretRotated(secretKey, newValue);
      } catch (SecretException e) {
        LOGGER.error("Failed to check secret rotation: {}", secretKey, e);
      }
    }, 60, 60, TimeUnit.SECONDS);
  }
}
```

**AWS Secrets Manager:**
```java
public class AWSSecretsManagerProvider implements SecretProvider {
  private SecretsManagerClient _client;

  @Override
  public void init(PinotConfiguration config) {
    String region = config.getProperty("aws.region");
    _client = SecretsManagerClient.builder()
        .region(Region.of(region))
        .build();
  }

  @Override
  public String getSecret(String secretKey) throws SecretException {
    try {
      GetSecretValueRequest request = GetSecretValueRequest.builder()
          .secretId(secretKey)
          .build();

      GetSecretValueResponse response = _client.getSecretValue(request);
      return response.secretString();
    } catch (ResourceNotFoundException e) {
      throw new SecretException("Secret not found: " + secretKey, e);
    }
  }
}
```

**Configuration:**
```properties
# Enable secret provider
pinot.security.secret.provider.class=org.apache.pinot.plugin.security.VaultSecretProvider

# Vault configuration
pinot.security.secret.vault.address=https://vault.example.com:8200
pinot.security.secret.vault.token=${VAULT_TOKEN}  # From env var
pinot.security.secret.vault.namespace=pinot

# Reference secrets in config
pinot.broker.database.password=secret:database/password
pinot.controller.storage.factory.s3.accessKey=secret:aws/s3/access-key
pinot.controller.tls.keystore.password=secret:tls/keystore-password
```

**Secret Reference Format:** `secret:<path>`

**Resolution Logic:**
```java
public class ConfigurationResolver {
  private final SecretProvider _secretProvider;

  public String resolveValue(String value) {
    if (value.startsWith("secret:")) {
      String secretKey = value.substring(7);  // Remove "secret:" prefix
      return _secretProvider.getSecretCached(secretKey, 300000);  // 5 min TTL
    }
    return value;  // Plain value
  }
}
```

### 2. OAuth2/OIDC Authentication

**OAuth2AuthProvider Implementation:**

```java
public class OAuth2AuthProvider implements AuthProvider {
  private OAuthClient _client;
  private String _tokenEndpoint;
  private String _introspectionEndpoint;
  private String _clientId;
  private String _clientSecret;

  @Override
  public void init(PinotConfiguration config) {
    _tokenEndpoint = config.getProperty("oauth2.token.endpoint");
    _introspectionEndpoint = config.getProperty("oauth2.introspection.endpoint");
    _clientId = config.getProperty("oauth2.client.id");
    _clientSecret = resolveSecret(config.getProperty("oauth2.client.secret"));

    _client = OAuthClient.builder()
        .tokenEndpoint(_tokenEndpoint)
        .introspectionEndpoint(_introspectionEndpoint)
        .build();
  }

  @Override
  public boolean validateToken(String token) {
    try {
      IntrospectionRequest request = IntrospectionRequest.builder()
          .token(token)
          .clientId(_clientId)
          .clientSecret(_clientSecret)
          .build();

      IntrospectionResponse response = _client.introspect(request);
      return response.isActive();
    } catch (OAuthException e) {
      LOGGER.warn("Token validation failed", e);
      return false;
    }
  }

  @Override
  public String getAuthToken() {
    TokenRequest request = TokenRequest.builder()
        .grantType("client_credentials")
        .clientId(_clientId)
        .clientSecret(_clientSecret)
        .build();

    TokenResponse response = _client.requestToken(request);
    return response.getAccessToken();
  }
}
```

**JWT Token Validation:**

```java
public class JWTAuthProvider implements AuthProvider {
  private JWTVerifier _verifier;

  @Override
  public void init(PinotConfiguration config) {
    String issuer = config.getProperty("jwt.issuer");
    String audience = config.getProperty("jwt.audience");
    String jwksUrl = config.getProperty("jwt.jwks.url");

    JWKSProvider jwksProvider = new UrlJwksProvider(new URL(jwksUrl));

    Algorithm algorithm = Algorithm.RSA256(jwksProvider);
    _verifier = JWT.require(algorithm)
        .withIssuer(issuer)
        .withAudience(audience)
        .build();
  }

  @Override
  public boolean validateToken(String token) {
    try {
      DecodedJWT jwt = _verifier.verify(token);
      return !jwt.getExpiresAt().before(new Date());
    } catch (JWTVerificationException e) {
      return false;
    }
  }

  public RequesterIdentity extractIdentity(String token) {
    DecodedJWT jwt = JWT.decode(token);
    String userId = jwt.getSubject();
    List<String> roles = jwt.getClaim("roles").asList(String.class);

    return new RequesterIdentity(userId, roles);
  }
}
```

### 3. Enhanced SQL Injection Prevention

**Comprehensive Input Sanitization:**

```java
public class EnhancedSqlSanitizer {

  // Blacklist patterns
  private static final Pattern[] INJECTION_PATTERNS = {
      Pattern.compile(".*;\\s*(DROP|DELETE|UPDATE|INSERT)\\s+.*", Pattern.CASE_INSENSITIVE),
      Pattern.compile(".*UNION\\s+SELECT.*", Pattern.CASE_INSENSITIVE),
      Pattern.compile(".*--.*"),  // SQL comments
      Pattern.compile(".*\\/\\*.*\\*\\/.*"),  // Multi-line comments
      Pattern.compile(".*xp_cmdshell.*", Pattern.CASE_INSENSITIVE),  // System commands
      Pattern.compile(".*EXEC(UTE)?\\s*\\(.*", Pattern.CASE_INSENSITIVE)  // Dynamic SQL
  };

  public static String sanitizeSql(String sql) {
    if (sql == null || sql.isEmpty()) {
      return sql;
    }

    // Remove trailing whitespace (existing)
    sql = sql.trim();

    // Check injection patterns
    for (Pattern pattern : INJECTION_PATTERNS) {
      if (pattern.matcher(sql).matches()) {
        throw new SqlInjectionException("Potentially malicious SQL detected");
      }
    }

    // Validate balanced quotes
    if (!hasBalancedQuotes(sql)) {
      throw new SqlInjectionException("Unbalanced quotes in SQL");
    }

    return sql;
  }

  private static boolean hasBalancedQuotes(String sql) {
    int singleQuotes = 0;
    int doubleQuotes = 0;

    for (int i = 0; i < sql.length(); i++) {
      char c = sql.charAt(i);
      if (c == '\'' && (i == 0 || sql.charAt(i - 1) != '\\')) {
        singleQuotes++;
      } else if (c == '"' && (i == 0 || sql.charAt(i - 1) != '\\')) {
        doubleQuotes++;
      }
    }

    return singleQuotes % 2 == 0 && doubleQuotes % 2 == 0;
  }
}
```

**Parameterized Queries at Calcite Level:**

```java
public class CalciteParameterizedQueryCompiler {

  public PinotQuery compileWithParameters(String sql, Map<String, Object> parameters) {
    // Replace placeholders with Calcite parameters
    SqlParser.Config config = SqlParser.config()
        .withLex(Lex.MYSQL_ANSI)
        .withConformance(SqlConformanceEnum.BABEL);

    SqlParser parser = SqlParser.create(sql, config);
    SqlNode sqlNode = parser.parseQuery();

    // Bind parameters
    SqlNode boundNode = bindParameters(sqlNode, parameters);

    // Convert to PinotQuery
    return CalciteSqlCompiler.compileToPinotQuery(boundNode);
  }

  private SqlNode bindParameters(SqlNode node, Map<String, Object> parameters) {
    if (node instanceof SqlDynamicParam) {
      SqlDynamicParam param = (SqlDynamicParam) node;
      int index = param.getIndex();
      Object value = parameters.get("param" + index);

      // Create literal node (safe from injection)
      if (value instanceof String) {
        return SqlLiteral.createCharString((String) value, SqlParserPos.ZERO);
      } else if (value instanceof Number) {
        return SqlLiteral.createExactNumeric(value.toString(), SqlParserPos.ZERO);
      }
    }

    // Recurse for child nodes
    if (node instanceof SqlCall) {
      SqlCall call = (SqlCall) node;
      List<SqlNode> operands = new ArrayList<>();
      for (SqlNode operand : call.getOperandList()) {
        operands.add(bindParameters(operand, parameters));
      }
      return call.getOperator().createCall(call.getParserPosition(), operands.toArray(new SqlNode[0]));
    }

    return node;
  }
}
```

**JDBC Driver Update:**

```java
public class PinotPreparedStatement extends PinotStatement implements PreparedStatement {

  private final String _sql;
  private final Map<Integer, Object> _parameters = new HashMap<>();

  @Override
  public void setString(int parameterIndex, String x) throws SQLException {
    // Store parameter (NOT string concatenation!)
    _parameters.put(parameterIndex, x);
  }

  @Override
  public ResultSet executeQuery() throws SQLException {
    // Compile with parameters (injection-safe)
    PinotQuery query = _compiler.compileWithParameters(_sql, _parameters);

    // Execute compiled query
    return executeCompiledQuery(query);
  }
}
```

### 4. Secure-by-Default Configuration

**New Security Defaults:**

```java
public class SecurityDefaults {

  public static final boolean DEFAULT_AUTH_REQUIRED = true;  // Changed from false
  public static final boolean DEFAULT_TLS_ENABLED = true;    // Changed from false
  public static final boolean DEFAULT_AUDIT_ENABLED = true;

  public static PinotConfiguration applySecureDefaults(PinotConfiguration config) {
    // Enforce authentication
    if (!config.containsKey("pinot.broker.auth.enabled")) {
      config.setProperty("pinot.broker.auth.enabled", "true");
    }

    // Require at least Basic Auth
    if (!config.containsKey("pinot.broker.auth.provider.class")) {
      config.setProperty("pinot.broker.auth.provider.class",
          "org.apache.pinot.broker.auth.BasicAuthProvider");
    }

    // Enable TLS
    if (!config.containsKey("pinot.broker.tls.enabled")) {
      config.setProperty("pinot.broker.tls.enabled", "true");
    }

    // Enable audit logging
    if (!config.containsKey("pinot.audit.enabled")) {
      config.setProperty("pinot.audit.enabled", "true");
    }

    return config;
  }
}
```

**Insecure Mode (Opt-In):**

```properties
# Explicitly disable security (for development only)
pinot.security.insecure.mode=true  # Shows WARNING in logs
```

### 5. Comprehensive Audit Logging

**Audit Event Types:**

```java
public enum AuditEventType {
  // Authentication
  AUTH_LOGIN_SUCCESS,
  AUTH_LOGIN_FAILURE,
  AUTH_LOGOUT,
  AUTH_TOKEN_REFRESH,

  // Authorization
  AUTHZ_ALLOW,
  AUTHZ_DENY,

  // Data Access
  QUERY_EXECUTE,
  QUERY_TIMEOUT,
  QUERY_ERROR,

  // Admin Operations
  TABLE_CREATE,
  TABLE_UPDATE,
  TABLE_DELETE,
  SCHEMA_CREATE,
  SCHEMA_UPDATE,
  SEGMENT_UPLOAD,
  SEGMENT_DELETE,

  // Configuration
  CONFIG_UPDATE,
  CONFIG_VIEW
}
```

**Audit Logger:**

```java
public class AuditLogger {

  private final AuditSink _sink;

  public void log(AuditEvent event) {
    try {
      _sink.write(event);

      // Also log to SLF4J for local debugging
      LOGGER.info("AUDIT: {} by {} on {} - {}",
          event.getType(),
          event.getPrincipal(),
          event.getResource(),
          event.getResult());

    } catch (Exception e) {
      // Never fail request due to audit logging
      LOGGER.error("Failed to write audit log", e);
    }
  }

  public void logQueryExecution(RequesterIdentity identity, String query, boolean success) {
    AuditEvent event = AuditEvent.builder()
        .type(AuditEventType.QUERY_EXECUTE)
        .timestamp(System.currentTimeMillis())
        .principal(identity.getUserId())
        .resource("SQL:" + truncate(query, 200))
        .result(success ? "SUCCESS" : "FAILURE")
        .metadata(Map.of("query_length", query.length()))
        .build();

    log(event);
  }

  public void logAuthorizationDecision(RequesterIdentity identity, String resource,
                                      boolean allowed) {
    AuditEvent event = AuditEvent.builder()
        .type(allowed ? AuditEventType.AUTHZ_ALLOW : AuditEventType.AUTHZ_DENY)
        .timestamp(System.currentTimeMillis())
        .principal(identity.getUserId())
        .resource(resource)
        .result(allowed ? "ALLOW" : "DENY")
        .build();

    log(event);
  }
}
```

**Audit Sinks:**

```java
// File-based (default)
public class FileAuditSink implements AuditSink {
  private final BufferedWriter _writer;

  @Override
  public void write(AuditEvent event) throws IOException {
    String json = objectMapper.writeValueAsString(event);
    _writer.write(json);
    _writer.newLine();
    _writer.flush();
  }
}

// Kafka-based (for centralized logging)
public class KafkaAuditSink implements AuditSink {
  private final KafkaProducer<String, String> _producer;
  private final String _topic;

  @Override
  public void write(AuditEvent event) {
    String json = objectMapper.writeValueAsString(event);
    ProducerRecord<String, String> record = new ProducerRecord<>(_topic, json);
    _producer.send(record);
  }
}
```

## Implementation Plan

### Phase 1: Secret Management (4 weeks)
1. Implement `SecretProvider` SPI
2. Add Vault and AWS Secrets Manager implementations
3. Update configuration parser to resolve `secret:` references
4. Migration tool for existing configs
5. Documentation and examples

### Phase 2: OAuth2/JWT Support (4 weeks)
1. Implement `OAuth2AuthProvider`
2. Implement `JWTAuthProvider`
3. Token refresh mechanism
4. Integration tests with mock OAuth server
5. Documentation for common providers (Auth0, Okta, Keycloak)

### Phase 3: SQL Injection Prevention (3 weeks)
1. Enhanced sanitization in `ParserUtils`
2. Parameterized query support in Calcite compiler
3. Update JDBC driver
4. Security testing with OWASP test suite
5. Documentation

### Phase 4: Secure Defaults (2 weeks)
1. Update default configurations
2. Add insecure mode flag
3. Migration guide for existing deployments
4. Warning messages for insecure configs

### Phase 5: Audit Logging (3 weeks)
1. Define audit event schema
2. Implement audit logger and sinks
3. Integrate into authorization points
4. Add query logging
5. Dashboards and alerting

### Phase 6: Integration & Testing (4 weeks)
1. End-to-end security testing
2. Penetration testing
3. Compliance validation (SOC2 checklist)
4. Performance testing (overhead < 5%)
5. Documentation finalization

**Total Duration:** ~20 weeks (5 months)

## Backwards Compatibility

**Breaking Changes:**
- New installations will require authentication by default
- TLS will be enabled by default

**Migration Path:**
1. Deploy with `pinot.security.insecure.mode=true` (preserves current behavior)
2. Configure authentication provider
3. Test in staging environment
4. Disable insecure mode in production
5. Enable TLS
6. Configure secret provider
7. Enable audit logging

**Deprecation Timeline:**
- Version N: Introduce secure defaults with insecure mode option
- Version N+1: Show deprecation warnings for insecure mode
- Version N+2: Remove insecure mode (require authentication)

## Alternatives Considered

1. **External Auth Gateway (e.g., Envoy, NGINX)**
   - Pros: Centralized auth, no Pinot changes
   - Cons: Additional infrastructure, no fine-grained table-level auth
   - Decision: Complement, not replace internal auth

2. **Kerberos Authentication**
   - Pros: Enterprise standard
   - Cons: Complex setup, less cloud-friendly than OAuth2
   - Decision: Consider as additional provider, not primary focus

3. **Field-Level Encryption**
   - Pros: Column-level data protection
   - Cons: Breaks indexes, complex key management
   - Decision: Out of scope, document workarounds

## Open Questions

1. Should we support SAML in addition to OAuth2/OIDC?
2. What's the retention policy for audit logs?
3. Should secret rotation trigger cluster restart or hot reload?
4. Minimum TLS version (1.2 or 1.3)?

## Success Metrics

- Zero production security incidents
- SOC2 compliance achieved
- < 5% performance overhead
- Secret rotation without downtime
- 100% audit coverage for sensitive operations

---
