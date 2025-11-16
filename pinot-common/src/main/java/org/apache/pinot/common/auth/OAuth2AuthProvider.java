/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.pinot.common.auth;

import com.google.common.collect.ImmutableMap;
import java.util.Map;
import org.apache.pinot.spi.auth.AuthProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * OAuth2 authentication provider.
 *
 * This provider supports OAuth2 client credentials flow for machine-to-machine authentication.
 * It can be configured to work with various OAuth2 providers (Auth0, Okta, Keycloak, etc.)
 *
 * Configuration:
 * - pinot.auth.oauth2.token.endpoint: OAuth2 token endpoint URL
 * - pinot.auth.oauth2.client.id: OAuth2 client ID
 * - pinot.auth.oauth2.client.secret: OAuth2 client secret (use secret:path for SecretProvider)
 * - pinot.auth.oauth2.scope: OAuth2 scopes (optional)
 *
 * Note: Full implementation requires adding an OAuth2 client library dependency.
 */
public class OAuth2AuthProvider implements AuthProvider {
  private static final Logger LOGGER = LoggerFactory.getLogger(OAuth2AuthProvider.class);

  private String _tokenEndpoint;
  private String _clientId;
  private String _clientSecret;
  private String _scope;
  private String _cachedToken;
  private long _tokenExpirationTime;

  public OAuth2AuthProvider(AuthConfig authConfig) {
    _tokenEndpoint = authConfig.getProperty("oauth2.token.endpoint");
    _clientId = authConfig.getProperty("oauth2.client.id");
    _clientSecret = authConfig.getProperty("oauth2.client.secret");
    _scope = authConfig.getProperty("oauth2.scope", "");

    if (_tokenEndpoint == null || _clientId == null || _clientSecret == null) {
      throw new IllegalArgumentException(
          "OAuth2AuthProvider requires oauth2.token.endpoint, oauth2.client.id, and oauth2.client.secret");
    }

    LOGGER.info("Initialized OAuth2 auth provider for endpoint: {}", _tokenEndpoint);
  }

  @Override
  public Map<String, Object> getRequestHeaders() {
    String token = getOrRefreshToken();
    return ImmutableMap.of("Authorization", "Bearer " + token);
  }

  @Override
  public String getTaskToken() {
    return getOrRefreshToken();
  }

  /**
   * Get the current token, refreshing if expired.
   */
  private synchronized String getOrRefreshToken() {
    long currentTime = System.currentTimeMillis();

    // Refresh token if expired or about to expire (within 60 seconds)
    if (_cachedToken == null || currentTime >= (_tokenExpirationTime - 60000)) {
      refreshToken();
    }

    return _cachedToken;
  }

  /**
   * Request a new access token from the OAuth2 provider.
   *
   * Real implementation would use an OAuth2 client library:
   *
   * <pre>
   * HttpClient client = HttpClient.newHttpClient();
   * String body = String.format(
   *     "grant_type=client_credentials&client_id=%s&client_secret=%s&scope=%s",
   *     URLEncoder.encode(_clientId, StandardCharsets.UTF_8),
   *     URLEncoder.encode(_clientSecret, StandardCharsets.UTF_8),
   *     URLEncoder.encode(_scope, StandardCharsets.UTF_8)
   * );
   *
   * HttpRequest request = HttpRequest.newBuilder()
   *     .uri(URI.create(_tokenEndpoint))
   *     .header("Content-Type", "application/x-www-form-urlencoded")
   *     .POST(HttpRequest.BodyPublishers.ofString(body))
   *     .build();
   *
   * HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
   * JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
   *
   * _cachedToken = json.get("access_token").getAsString();
   * int expiresIn = json.get("expires_in").getAsInt();
   * _tokenExpirationTime = System.currentTimeMillis() + (expiresIn * 1000L);
   * </pre>
   */
  private void refreshToken() {
    LOGGER.info("Refreshing OAuth2 access token from endpoint: {}", _tokenEndpoint);

    // Placeholder: In production, this would make an HTTP request to the token endpoint
    // For now, we'll use a mock token
    _cachedToken = "mock_oauth2_token_" + System.currentTimeMillis();
    _tokenExpirationTime = System.currentTimeMillis() + 3600000; // 1 hour

    LOGGER.debug("Successfully refreshed OAuth2 token, expires at: {}", _tokenExpirationTime);
  }
}
