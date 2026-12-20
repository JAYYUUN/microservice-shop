package shop.order;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.text.ParseException;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class CustomerTokens {
    private final String issuer;
    private final RSASSAVerifier verifier;

    CustomerTokens(@Value("${JWT_ISSUER:microservice-shop/auth}") String issuer,
                   @Value("${JWT_PUBLIC_KEY_FILE}") String keyFile) throws Exception {
        this.issuer = issuer;
        var key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Files.readAllBytes(Path.of(keyFile))));
        verifier = new RSASSAVerifier(key);
    }

    long require(String authorization) {
        return require(authorization, false);
    }

    void requireAdmin(String authorization) {
        require(authorization, true);
    }

    private long require(String authorization, boolean admin) {
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            try {
                SignedJWT token = SignedJWT.parse(authorization.substring(7).trim());
                if (JWSAlgorithm.RS256.equals(token.getHeader().getAlgorithm()) && token.verify(verifier)) {
                    var claims = token.getJWTClaimsSet();
                    String expectedIssuer = admin ? issuer + "/admin" : issuer;
                    if (expectedIssuer.equals(claims.getIssuer()) &&
                            (!admin || java.util.List.of("catalog-admin").equals(claims.getAudience())) &&
                            claims.getExpirationTime() != null &&
                            claims.getExpirationTime().toInstant().isAfter(Instant.now()) &&
                            claims.getSubject() != null) {
                        long id = Long.parseLong(claims.getSubject());
                        if (id > 0 && Long.toString(id).equals(claims.getSubject())) {
                            return id;
                        }
                    }
                }
            } catch (ParseException | JOSEException | NumberFormatException ignored) {
                // Invalid and missing tokens use the same response.
            }
        }
        throw new ApiError(401, "UNAUTHORIZED", "로그인이 필요합니다.");
    }
}
