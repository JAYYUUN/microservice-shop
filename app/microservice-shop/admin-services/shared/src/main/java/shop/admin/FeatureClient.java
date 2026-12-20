package shop.admin;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class FeatureClient {
    private final RestClient backend;

    FeatureClient(@Value("${admin.backend-url}") String url) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(35));
        backend = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    public RestClient backend() {
        return backend;
    }
}
