package shop.admin;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@RestController
class AdminFeatureGateway {
    private final AdminBackends clients;

    AdminFeatureGateway(AdminBackends clients) {
        this.clients = clients;
    }

    @RequestMapping(
            path = {"/{section:products|accounts|orders}", "/{section:products|accounts|orders}/**"},
            method = {RequestMethod.GET, RequestMethod.POST})
    ResponseEntity<byte[]> forward(@PathVariable String section, @AuthenticationPrincipal AdminSession admin,
                                   HttpServletRequest request) throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (request.getQueryString() != null) {
            uri += "?" + request.getQueryString();
        }
        var csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        var feature = clients.feature(section);
        var remote = feature.client().method(HttpMethod.valueOf(request.getMethod())).uri(feature.uri(uri))
                .headers(headers -> {
                    headers.setBearerAuth(admin.accessToken());
                    headers.set("X-Admin-Csrf", csrf.getToken());
                });
        if (request.getMethod().equals("POST")) {
            addForm(remote, request);
        }
        try {
            return remote.exchange((outbound, upstream) -> {
                var status = upstream.getStatusCode();
                if (status.value() == 401) {
                    SecurityContextHolder.clearContext();
                    var session = request.getSession(false);
                    if (session != null) session.invalidate();
                    return ResponseEntity.status(HttpStatus.SEE_OTHER)
                            .location(URI.create(request.getContextPath() + "/login?expired")).build();
                }
                var response = ResponseEntity.status(status);
                URI location = upstream.getHeaders().getLocation();
                if (location != null) {
                    String path = location.getRawPath();
                    if (path == null || !path.startsWith(request.getContextPath() + "/") || path.startsWith("//")) {
                        return unavailable();
                    }
                    String query = location.getRawQuery();
                    return response.location(URI.create(path + (query == null ? "" : "?" + query))).build();
                }
                MediaType type = upstream.getHeaders().getContentType();
                if (type != null) response.contentType(type);
                byte[] body = upstream.getBody().readNBytes(4 * 1024 * 1024 + 1);
                if (body.length > 4 * 1024 * 1024) return unavailable();
                return response.body(body);
            });
        } catch (RestClientException error) {
            return unavailable();
        }
    }

    private void addForm(RestClient.RequestBodySpec remote, HttpServletRequest request)
            throws IOException, ServletException {
        String contentType = request.getContentType();
        if (contentType != null && MediaType.MULTIPART_FORM_DATA.isCompatibleWith(MediaType.parseMediaType(contentType))) {
            var parts = new LinkedMultiValueMap<String, Object>();
            for (var part : request.getParts()) {
                if (part.getName().equals("_csrf")) continue;
                if (part.getSubmittedFileName() != null) {
                    var headers = new HttpHeaders();
                    headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
                    headers.setContentDispositionFormData(part.getName(), "upload");
                    try (var stream = part.getInputStream()) {
                        parts.add(part.getName(), new HttpEntity<>(new ByteArrayResource(stream.readAllBytes()), headers));
                    }
                } else {
                    parts.add(part.getName(), request.getParameter(part.getName()));
                }
            }
            remote.contentType(MediaType.MULTIPART_FORM_DATA).body(parts);
        } else {
            var fields = new LinkedMultiValueMap<String, String>();
            request.getParameterMap().forEach((key, values) -> {
                if (!key.equals("_csrf")) fields.addAll(key, Arrays.asList(values));
            });
            remote.contentType(MediaType.APPLICATION_FORM_URLENCODED).body(fields);
        }
    }

    private ResponseEntity<byte[]> unavailable() {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .contentType(MediaType.parseMediaType("text/plain;charset=UTF-8"))
                .body("관리 서비스에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요."
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
