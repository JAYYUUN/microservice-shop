package shop.order;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class OrderAuthentication implements WebMvcConfigurer, HandlerInterceptor {
    static final String CUSTOMER_ID = "shop.order.customerId";
    private final CustomerTokens tokens;

    OrderAuthentication(CustomerTokens tokens) {
        this.tokens = tokens;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/v1/orders");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (HttpMethod.POST.matches(request.getMethod())) {
            long customerId = tokens.require(request.getHeader(HttpHeaders.AUTHORIZATION));
            request.setAttribute(CUSTOMER_ID, customerId);
        }
        return true;
    }
}
