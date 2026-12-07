package com.zuunr.studentswebA;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * "GET /students" - the one demo endpoint showing the whole chain: Spring Security has already
 * verified the caller's own token (see SecurityConfig) before this method runs, so
 * {@code authentication.getToken()} is a verified token for *A*, representing whichever user
 * students-client signed in as. This exchanges it for a token for B (OnBehalfOfTokenExchange)
 * and calls B with that - B's own PreOperationAccessController then enforces, independently of
 * anything A says, that this request only ever sees that same user's own data.
 */
@RestController
public class StudentsProxyController {

    private final OnBehalfOfTokenExchange onBehalfOfTokenExchange;
    private final String studentsApiBBaseUrl;
    private final HttpClient httpClient = HttpClient.newHttpClient();

    public StudentsProxyController(
            OnBehalfOfTokenExchange onBehalfOfTokenExchange,
            @Value("${students-web-a.students-api-b.base-url}") String studentsApiBBaseUrl) {
        this.onBehalfOfTokenExchange = onBehalfOfTokenExchange;
        this.studentsApiBBaseUrl = studentsApiBBaseUrl;
    }

    @GetMapping("/students")
    public ResponseEntity<String> students(JwtAuthenticationToken authentication) {
        Jwt incomingToken = authentication.getToken();
        String tokenForB = onBehalfOfTokenExchange.exchange(incomingToken.getTokenValue());

        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(studentsApiBBaseUrl + "/students"))
                    .header("authorization", "Bearer " + tokenForB)
                    .header("accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            return ResponseEntity.status(response.statusCode()).body(response.body());
        } catch (IOException | InterruptedException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body("Call to students-api-B failed: " + e.getMessage());
        }
    }
}
