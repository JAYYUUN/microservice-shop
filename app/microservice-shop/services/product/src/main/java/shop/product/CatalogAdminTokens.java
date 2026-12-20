package shop.product;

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
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class CatalogAdminTokens {
    private final String issuer;
    private final RSASSAVerifier verifier;

    CatalogAdminTokens(@Value("${JWT_ISSUER:microservice-shop/auth}") String issuer,
                       @Value("${JWT_PUBLIC_KEY_FILE}") String keyFile) throws Exception {
        this.issuer = issuer + "/admin";
        var key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Files.readAllBytes(Path.of(keyFile))));
        verifier = new RSASSAVerifier(key);
    }

    long require(String authorization) {
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            try {
                SignedJWT token = SignedJWT.parse(authorization.substring(7).trim());
                if (JWSAlgorithm.RS256.equals(token.getHeader().getAlgorithm()) && token.verify(verifier)) {
                    var claims = token.getJWTClaimsSet();
                    if (issuer.equals(claims.getIssuer()) && List.of("catalog-admin").equals(claims.getAudience())
                            && claims.getExpirationTime() != null
                            && claims.getExpirationTime().toInstant().isAfter(Instant.now())) {
                        long id = Long.parseLong(claims.getSubject());
                        if (id > 0) {
                            return id;
                        }
                    }
                }
            } catch (ParseException | JOSEException | NumberFormatException ignored) {
                // Malformed credentials use the same response as missing credentials.
            }
        }
        throw new ApiError(401, "UNAUTHORIZED", "관리자 로그인이 필요합니다.");
    }
}
