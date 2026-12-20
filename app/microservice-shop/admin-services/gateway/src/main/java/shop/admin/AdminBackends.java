package shop.admin;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class AdminBackends {
    private final RestClient auth;
    private final Feature products;
    private final Feature accounts;
    private final Feature orders;

    record Feature(RestClient client, URI origin) {
        URI uri(String path) {
            return origin.resolve(path);
        }
    }

    AdminBackends(@Value("${admin.auth-url}") String authUrl,
                  @Value("${admin.products-url}") String productsUrl,
                  @Value("${admin.accounts-url}") String accountsUrl,
                  @Value("${admin.orders-url}") String ordersUrl) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(45));
        this.auth = RestClient.builder().requestFactory(factory).baseUrl(authUrl).build();
        var featureClient = RestClient.builder().requestFactory(factory).build();
        this.products = new Feature(featureClient, URI.create(productsUrl));
        this.accounts = new Feature(featureClient, URI.create(accountsUrl));
        this.orders = new Feature(featureClient, URI.create(ordersUrl));
    }

    public RestClient auth() {
        return auth;
    }

    Feature feature(String section) {
        return switch (section) {
            case "products" -> products;
            case "accounts" -> accounts;
            case "orders" -> orders;
            default -> throw new IllegalArgumentException("Unknown administrator section");
        };
    }
}
