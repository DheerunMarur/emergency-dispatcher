package hospital.client;

import hospital.server.Json;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Talks to the local hospital server. Each window holds one of these after logging in.
 * Methods return plain maps and lists; the server does all the rule checking.
 */
public class RemoteClient {

    private final String base;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private String token;
    private String userId;
    private String username;
    private String role;

    public RemoteClient(String baseUrl) {
        this.base = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    }

    public void login(String username, String password, String role) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("password", password);
        body.put("role", role);
        Map<String, Object> reply = asMap(send("POST", "api/login", body, false));
        this.token = (String) reply.get("token");
        this.userId = (String) reply.get("userId");
        this.username = (String) reply.get("username");
        this.role = (String) reply.get("role");
    }

    public void logout() {
        if (token != null) {
            try {
                send("POST", "api/logout", new LinkedHashMap<>(), true);
            } catch (ApiException ignored) {
                // the session may already have ended
            }
        }
        token = null;
    }

    public String getUserId() { return userId; }
    public String getUsername() { return username; }
    public String getRole() { return role; }

    /** Waiting queue, in priority order. */
    public List<Map<String, Object>> queue() { return rows("api/queue"); }

    /** On-duty doctors with their status. */
    public List<Map<String, Object>> doctors() { return rows("api/doctors"); }

    /** Trauma bays, theatres and equipment. */
    public List<Map<String, Object>> resources() { return rows("api/resources"); }

    /** Calls an action endpoint, e.g. "dispatch", "break", "treatment-done". */
    public Map<String, Object> action(String name, Map<String, Object> body) {
        return asMap(send("POST", "api/" + name, body, true));
    }

    private List<Map<String, Object>> rows(String path) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : asList(send("GET", path, null, true))) {
            out.add(asMap(o));
        }
        return out;
    }

    private Object send(String method, String path, Map<String, Object> body, boolean authenticated) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json; charset=utf-8");
        if (authenticated) {
            if (token == null) {
                throw new ApiException(401, "You are not logged in.");
            }
            b.header("Authorization", "Bearer " + token);
        }
        String payload = body == null ? "" : Json.encode(body);
        b.method(method, HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
        try {
            HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            Object parsed = res.body().isEmpty() ? null : Json.parse(res.body());
            if (res.statusCode() / 100 != 2) {
                String msg = parsed instanceof Map ? String.valueOf(((Map<?, ?>) parsed).get("error")) : res.body();
                throw new ApiException(res.statusCode(), msg);
            }
            return parsed;
        } catch (IOException e) {
            throw new ApiException(0, "Cannot reach the hospital server. Is it running?");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(0, "The request was interrupted.");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        if (!(o instanceof Map)) throw new ApiException(0, "Unexpected reply from the server.");
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object o) {
        if (!(o instanceof List)) throw new ApiException(0, "Unexpected reply from the server.");
        return (List<Object>) o;
    }
}
