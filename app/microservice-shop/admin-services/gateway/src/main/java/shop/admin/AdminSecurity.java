package shop.admin;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class AdminSecurity {
    record Credentials(String email, String password) {}
    record LoginResult(String accessToken) {}

    @Bean
    SecurityFilterChain adminFilterChain(HttpSecurity http, AuthenticationProvider adminProvider,
                                      @Value("${admin.require-https}") boolean requireHttps) throws Exception {
        if (requireHttps) {
            http.addFilterBefore(new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                FilterChain chain) throws ServletException, IOException {
                    if (!request.isSecure() && !request.getRequestURI().equals(request.getContextPath() + "/healthz")) {
                        response.setStatus(426);
                        response.setContentType("text/plain;charset=UTF-8");
                        response.getWriter().write("관리자 화면에는 HTTPS 연결이 필요합니다.");
                        return;
                    }
                    chain.doFilter(request, response);
                }
            }, SecurityContextHolderFilter.class);
        }
        http.authenticationProvider(adminProvider)
                .authorizeHttpRequests(auth -> auth.requestMatchers("/login", "/admin.css", "/healthz", "/error").permitAll()
                        .anyRequest().hasRole("ADMIN"))
                .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/products", true)
                        .failureUrl("/login?error").permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login?logout").deleteCookies("SHOP_ADMIN_SESSION"));
        return http.build();
    }

    @Bean
    AuthenticationProvider adminProvider(AdminBackends clients) {
        return new AuthenticationProvider() {
            @Override
            public Authentication authenticate(Authentication request) {
                String email = request.getName().strip().toLowerCase(Locale.ROOT);
                String password = String.valueOf(request.getCredentials());
                if (email.isBlank() || email.length() > 254 || password.isEmpty() || password.length() > 72) {
                    throw new BadCredentialsException("Invalid credentials");
                }
                try {
                    LoginResult result = clients.auth().post().uri("/api/v1/auth/admin-login")
                            .body(new Credentials(email, password)).retrieve().body(LoginResult.class);
                    if (result == null || result.accessToken() == null || result.accessToken().isBlank()) {
                        throw new AuthenticationServiceException("Missing admin session");
                    }
                    return UsernamePasswordAuthenticationToken.authenticated(
                            new AdminSession(email, result.accessToken()), null,
                            AuthorityUtils.createAuthorityList("ROLE_ADMIN"));
                } catch (RestClientResponseException error) {
                    if (error.getStatusCode().is4xxClientError()) {
                        throw new BadCredentialsException("Invalid credentials");
                    }
                    throw new AuthenticationServiceException("Authentication service unavailable");
                } catch (RestClientException error) {
                    throw new AuthenticationServiceException("Authentication service unavailable");
                }
            }

            @Override
            public boolean supports(Class<?> type) {
                return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);
            }
        };
    }
}
