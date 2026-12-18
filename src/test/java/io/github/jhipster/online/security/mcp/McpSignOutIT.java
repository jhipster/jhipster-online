/**
 * Copyright 2017-2024 the original author or authors from the JHipster project.
 *
 * This file is part of the JHipster Online project, see https://github.com/jhipster/jhipster-online
 * for more information.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.jhipster.online.security.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.jhipster.online.JhonlineApp;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * The website ends the session of the assistant sign-in page with the CSRF token that page keeps in a cookie. On a real
 * Tomcat, with a browser's cookie jar: MockMvc keeps no cookies, and its CSRF support replaces the token repository.
 */
@SpringBootTest(classes = JhonlineApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpSignOutIT {

    private static final String CSRF_COOKIE = "XSRF-TOKEN";

    private final CookieManager cookies = new CookieManager();

    private final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();

    @LocalServerPort
    private int port;

    @Test
    void aWebsiteWhoseCsrfCookieIsGoneGetsANewOneFromTheRefusedSignOutAndSignsOut() throws Exception {
        assertThat(send(get("/login")).statusCode()).isEqualTo(200);
        String token = csrfCookie().orElseThrow();
        HttpResponse<Void> signIn = send(
            HttpRequest.newBuilder(uri("/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("X-XSRF-TOKEN", token)
                .POST(HttpRequest.BodyPublishers.ofString("username=user&password=" + URLEncoder.encode("user", StandardCharsets.UTF_8)))
                .build()
        );
        assertThat(signIn.statusCode()).isEqualTo(302);
        assertThat(signIn.headers().firstValue("Location").orElseThrow()).doesNotContain("error");

        // The CSRF cookie goes (cleared with the site data, or expired) while the session cookie stays
        cookies
            .getCookieStore()
            .getCookies()
            .stream()
            .filter(cookie -> CSRF_COOKIE.equals(cookie.getName()))
            .toList()
            .forEach(cookie -> cookies.getCookieStore().remove(null, cookie));
        assertThat(csrfCookie()).isEmpty();

        // Refused without the token, and the refusal sets a new cookie: the website's retry sends it
        assertThat(send(signOut(null)).statusCode()).isEqualTo(403);
        assertThat(send(signOut(csrfCookie().orElseThrow())).statusCode()).isEqualTo(204);
        // The session is over: the consent page asks to sign in again
        assertThat(send(get("/oauth2/consent?client_id=x&scope=jdl:read&state=s")).statusCode()).isEqualTo(302);
    }

    @Test
    void aWebsiteThatNeverUsedTheSignInPageCanStillSignOutOfIt() throws Exception {
        // The website cannot tell a browser that never used the page from one whose CSRF cookie is gone: it always signs out
        assertThat(send(signOut(null)).statusCode()).isEqualTo(403);
        assertThat(send(signOut(csrfCookie().orElseThrow())).statusCode()).isEqualTo(204);
    }

    private Optional<String> csrfCookie() {
        return cookies
            .getCookieStore()
            .getCookies()
            .stream()
            .filter(cookie -> CSRF_COOKIE.equals(cookie.getName()))
            .map(HttpCookie::getValue)
            .findFirst();
    }

    private HttpRequest signOut(String token) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri("/login/sign-out")).POST(HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            request.header("X-XSRF-TOKEN", token);
        }
        return request.build();
    }

    private HttpRequest get(String path) {
        return HttpRequest.newBuilder(uri(path)).GET().build();
    }

    private HttpResponse<Void> send(HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.discarding());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
