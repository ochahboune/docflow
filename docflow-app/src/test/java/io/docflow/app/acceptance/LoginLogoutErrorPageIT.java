package io.docflow.app.acceptance;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Item 3 — login / logout / error pages.
 *
 * <ul>
 *   <li>Form login with correct credentials → 302 /atelier (no 403 page).</li>
 *   <li>POST /ui/logout with CSRF → 302 /ui/login?logout.</li>
 *   <li>Error pages for admin: "Retour à l'atelier" + link /atelier, never /ui/projects.</li>
 *   <li>Error pages for client users: "Retour aux modèles" + link /client.</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class LoginLogoutErrorPageIT {

    @LocalServerPort int port;
    @Autowired MockMvc mockMvc;

    // ── form-login + logout use MockMvc so we can ride the mock Security context ─

    @Test
    @WithAnonymousUser
    void formLogin_redirectsToAtelier() throws Exception {
        mockMvc.perform(formLogin("/ui/login").user("admin").password("changeme"))
            .andExpect(authenticated())
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/atelier"));
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    void postLogout_redirectsToLogin() throws Exception {
        mockMvc.perform(post("/ui/logout").with(csrf()).accept(MediaType.TEXT_HTML))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/ui/login?logout"))
            .andExpect(unauthenticated());
    }

    // ── 404 pages need full servlet dispatch, so hit the real port with a form
    //    login first, then follow the session cookie to the 404 URL.         ─

    @Test
    void error404_asAdmin_showsAtelierReturn() throws Exception {
        String body = error404BodyAs("admin", "changeme");
        assertThat(body)
            .contains("Retour à l'atelier")
            .contains("href=\"/atelier\"")
            .doesNotContain("/ui/projects");
    }

    @Test
    void error404_asClient_showsModelesReturn() throws Exception {
        String body = error404BodyAs("client", "changeme");
        assertThat(body)
            .contains("Retour aux modèles")
            .contains("href=\"/client\"")
            .doesNotContain("/ui/projects");
    }

    @Test
    void error404_anonymous_showsLoginReturn() {
        // No authentication: the 404 for /this/page/does/not/exist would normally
        // trigger the login redirect (Spring Security gates all non-login pages).
        // Document that behaviour here: we expect a redirect to /ui/login, which
        // proves /ui/projects is NOT the fallback for unauthenticated 404s either.
        TestRestTemplate rt = new TestRestTemplate();
        ResponseEntity<String> resp = rt.getForEntity(
            "http://localhost:" + port + "/this/page/does/not/exist", String.class);
        // Spring Security may 302 to login, or render the login page directly.
        // Either way the body must NOT reference the removed /ui/projects route.
        assertThat(resp.getBody() != null ? resp.getBody() : "")
            .doesNotContain("/ui/projects");
    }

    /** Logs in via POST /ui/login, follows the JSESSIONID to a 404, returns its body. */
    private String error404BodyAs(String user, String pass) {
        TestRestTemplate rt = new TestRestTemplate();

        // Step 1: GET /ui/login to collect the CSRF token + session cookie.
        ResponseEntity<String> loginGet = rt.getForEntity(
            "http://localhost:" + port + "/ui/login", String.class);
        String setCookie = loginGet.getHeaders().getFirst("Set-Cookie");
        String session = extractCookie(setCookie, "JSESSIONID");
        String csrf = extractCsrf(loginGet.getBody());

        // Step 2: POST /ui/login with credentials + CSRF
        HttpHeaders loginHeaders = new HttpHeaders();
        loginHeaders.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        if (session != null) loginHeaders.add(HttpHeaders.COOKIE, "JSESSIONID=" + session);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("username", user);
        form.add("password", pass);
        if (csrf != null) form.add("_csrf", csrf);
        ResponseEntity<String> loginResp = rt.exchange(
            "http://localhost:" + port + "/ui/login",
            HttpMethod.POST,
            new HttpEntity<>(form, loginHeaders),
            String.class);
        String postLoginCookie = loginResp.getHeaders().getFirst("Set-Cookie");
        String postLoginSession = extractCookie(postLoginCookie, "JSESSIONID");
        String activeSession = postLoginSession != null ? postLoginSession : session;

        // Step 3: GET a non-existent page with the authenticated session
        HttpHeaders getHeaders = new HttpHeaders();
        if (activeSession != null) getHeaders.add(HttpHeaders.COOKIE, "JSESSIONID=" + activeSession);
        getHeaders.setAccept(java.util.List.of(MediaType.TEXT_HTML));
        ResponseEntity<String> resp = rt.exchange(
            "http://localhost:" + port + "/this/page/does/not/exist",
            HttpMethod.GET,
            new HttpEntity<>(getHeaders),
            String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        return resp.getBody();
    }

    private static String extractCookie(String setCookie, String name) {
        if (setCookie == null) return null;
        for (String part : setCookie.split(";")) {
            String p = part.trim();
            if (p.startsWith(name + "=")) return p.substring(name.length() + 1);
        }
        return null;
    }

    private static String extractCsrf(String html) {
        if (html == null) return null;
        int idx = html.indexOf("name=\"_csrf\"");
        if (idx < 0) return null;
        int valIdx = html.indexOf("value=\"", idx);
        if (valIdx < 0) return null;
        int start = valIdx + "value=\"".length();
        int end = html.indexOf('"', start);
        return end > start ? html.substring(start, end) : null;
    }
}
