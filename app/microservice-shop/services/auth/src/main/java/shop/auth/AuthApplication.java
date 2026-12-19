package shop.auth;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
public class AuthApplication {
    public static void main(String[] args) {
        SpringApplication.run(AuthApplication.class, args);
    }
}

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {
    private static final int TOKEN_LIFETIME_SECONDS = 900;
    private final JdbcClient jdbc;
    private final String issuer;
    private final RSAPrivateKey key;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);
    private final String dummyHash = passwords.encode("unused-password-hash");

    AuthController(JdbcClient jdbc, @Value("${JWT_ISSUER:microservice-shop/auth}") String issuer,
                   @Value("${JWT_PRIVATE_KEY_FILE}") String privateKeyFile) throws Exception {
        this.jdbc = jdbc;
        this.issuer = issuer;
        this.key = (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(
                new PKCS8EncodedKeySpec(Files.readAllBytes(Path.of(privateKeyFile))));
    }

    record Signup(@Email @NotBlank @Size(max = 254) String email, @NotBlank @Size(min = 8, max = 72) String password) {}
    record Login(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 72) String password) {}
    record Customer(long id, String hash) {}

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> signup(@Valid @RequestBody Signup input) {
        if (input.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiError(400, "INVALID_REQUEST", "비밀번호는 UTF-8 기준 72바이트 이하여야 합니다.");
        }
        long id = jdbc.sql("""
                INSERT INTO customers(email, password_hash) VALUES (:email, :hash)
                ON CONFLICT (email) DO NOTHING RETURNING customer_id
                """).param("email", normalize(input.email())).param("hash", passwords.encode(input.password()))
                .query(Long.class).optional().orElseThrow(
                        () -> new ApiError(409, "EMAIL_ALREADY_REGISTERED", "이미 등록된 이메일입니다."));
        return Map.of("customerId", id);
    }

    @PostMapping("/login")
    Map<String, Object> login(@Valid @RequestBody Login input) throws JOSEException {
        Customer customer = jdbc.sql("SELECT customer_id, password_hash FROM customers WHERE email = :email")
                .param("email", normalize(input.email()))
                .query((rs, row) -> new Customer(rs.getLong(1), rs.getString(2))).optional().orElse(null);
        boolean matches = input.password().getBytes(StandardCharsets.UTF_8).length <= 72 &&
                passwords.matches(input.password(), customer == null ? dummyHash : customer.hash());
        if (customer == null || !matches) {
            throw new ApiError(401, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 올바르지 않습니다.");
        }
        SignedJWT token = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), new JWTClaimsSet.Builder()
                .issuer(issuer).subject(Long.toString(customer.id()))
                .expirationTime(Date.from(Instant.now().plusSeconds(TOKEN_LIFETIME_SECONDS))).build());
        token.sign(new RSASSASigner(key));
        return Map.of("accessToken", token.serialize(), "tokenType", "Bearer", "expiresIn", TOKEN_LIFETIME_SECONDS);
    }

    private String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
