package com.zuunr.studentswebA;

import com.zuunr.json.JsonObject;
import com.zuunr.json.JsonValue;
import com.zuunr.json.JsonValueFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/**
 * The actual On-Behalf-Of exchange: "A" trades the delegated access token it received from
 * students-client (issued *for A*) for a new access token *for B* (students-api-B), using
 * Microsoft's own On-Behalf-Of grant against Entra's token endpoint.
 * <p>
 * Deliberately not written as a generic "OAuth2 token exchange" abstraction: this grant
 * (<a href="https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-on-behalf-of-flow">
 * {@code grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer} + {@code requested_token_use=
 * on_behalf_of}</a>) is Microsoft's specific, pre-standard shape - the standardized RFC 8693
 * Token Exchange grant other providers implement uses a different grant_type and different
 * parameter names ({@code subject_token}/{@code subject_token_type} instead of
 * {@code assertion}). Pretending these are interchangeable would hide a real protocol mismatch,
 * so this class is written against Entra's documented behavior, not a fictional generic one.
 * This is also why it lives here, in "A", rather than in the generic dcentb framework: dcentb
 * ("B"'s role) only ever needs to *verify* the resulting access token, which is the part that
 * actually is provider-agnostic (see JwtAuthenticator).
 */
@Component
public class OnBehalfOfTokenExchange {

    private final String tokenEndpoint;
    private final String clientId;
    private final String clientSecret;
    private final String targetScope;
    private final HttpClient httpClient = HttpClient.newHttpClient();

    public OnBehalfOfTokenExchange(
            @Value("${students-web-a.entra.tenant-id}") String tenantId,
            @Value("${students-web-a.entra.client-id}") String clientId,
            @Value("${students-web-a.entra.client-secret}") String clientSecret,
            @Value("${students-web-a.obo.target-scope}") String targetScope) {
        this.tokenEndpoint = "https://login.microsoftonline.com/" + tenantId + "/oauth2/v2.0/token";
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.targetScope = targetScope;
    }

    /**
     * @param incomingAccessToken the token A itself was just called with - issued by Entra for
     *                            A's own audience, representing the signed-in user.
     * @return a new access token, issued by Entra for B's audience, still representing the same
     *         signed-in user - the only way A ever obtains one. There is no path from a mere
     *         client_id/client_secret to a token for an arbitrary other user.
     */
    public String exchange(String incomingAccessToken) {
        String form = "grant_type=" + encode("urn:ietf:params:oauth:grant-type:jwt-bearer")
                + "&client_id=" + encode(clientId)
                + "&client_secret=" + encode(clientSecret)
                + "&assertion=" + encode(incomingAccessToken)
                + "&scope=" + encode(targetScope)
                + "&requested_token_use=on_behalf_of";

        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(tokenEndpoint))
                    .header("content-type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("On-Behalf-Of token exchange failed: HTTP " + response.statusCode() + " " + response.body());
            }
            JsonObject tokenResponse = JsonValueFactory.create(response.body()).getJsonObject();
            String accessToken = tokenResponse.get("access_token", JsonValue.NULL).getString();
            if (accessToken == null) {
                throw new IllegalStateException("On-Behalf-Of token exchange did not return an access_token: " + response.body());
            }
            return accessToken;
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("On-Behalf-Of token exchange failed", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
