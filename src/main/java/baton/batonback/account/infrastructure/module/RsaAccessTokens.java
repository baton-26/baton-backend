package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** 키 식별자는 공개키 지문으로 정한다. 서명 키를 바꾸면 이전 접근 토큰을 즉시 거절한다. */
@Component
class RsaAccessTokens implements AccessTokens {

    private static final String ISSUER = "baton-auth";
    private static final String AUDIENCE = "baton-api";

    private final RSASSASigner signer;
    private final RSASSAVerifier verifier;
    private final String kid;
    private final Clock clock;

    /** 명시한 로컬 환경과 테스트 외에는 키가 없거나 형식이 다르면 기동을 중단한다. */
    RsaAccessTokens(@Value("${baton.jwt.private-key:}") String key, Environment environment, Clock clock)
            throws GeneralSecurityException, JOSEException {
        this.clock = clock;
        KeyFactory factory = KeyFactory.getInstance("RSA");
        RSAPrivateCrtKey privateKey;
        if (key.isBlank() && environment.matchesProfiles("local", "test")) {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            privateKey = (RSAPrivateCrtKey) generator.generateKeyPair().getPrivate();
        } else {
            if (key.isBlank()) {
                throw new IllegalStateException("JWT 서명 키를 설정해야 합니다.");
            }
            privateKey = (RSAPrivateCrtKey) factory.generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(key)));
        }
        if (privateKey.getModulus().bitLength() < 2048) {
            throw new IllegalStateException("RSA 키는 2048비트 이상이어야 합니다.");
        }
        var publicKey = (RSAPublicKey) factory.generatePublic(new RSAPublicKeySpec(
                privateKey.getModulus(), privateKey.getPublicExponent()));
        signer = new RSASSASigner(privateKey);
        verifier = new RSASSAVerifier(publicKey);
        kid = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(publicKey.getEncoded()));
    }

    /** {@inheritDoc} */
    @Override
    public String issue(Claims data) {
        var claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER).audience(AUDIENCE).subject(data.accountId().toString())
                .claim("role", data.role()).claim("sid", data.sid().toString())
                .claim("credential_version", data.version())
                .issueTime(Date.from(clock.instant())).expirationTime(Date.from(data.expires())).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(), claims);
        try {
            jwt.sign(signer);
            return jwt.serialize();
        } catch (JOSEException failure) {
            throw new IllegalStateException("접근 토큰을 발급할 수 없습니다.");
        }
    }

    /** 서명 전에는 토큰이 제공하는 키나 사용자 정보를 신뢰하지 않는다. */
    @Override
    public Claims parse(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm())
                    || !kid.equals(jwt.getHeader().getKeyID()) || !jwt.verify(verifier)) {
                throw invalid();
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            var issued = claims.getIssueTime().toInstant();
            var expires = claims.getExpirationTime().toInstant();
            if (!ISSUER.equals(claims.getIssuer()) || !List.of(AUDIENCE).equals(claims.getAudience())
                    || issued.isAfter(clock.instant()) || !expires.isAfter(issued)
                    || expires.isAfter(issued.plus(Duration.ofMinutes(10)))) {
                throw invalid();
            }
            return new Claims(UUID.fromString(claims.getSubject()), claims.getStringClaim("role"),
                    claims.getIntegerClaim("credential_version"), UUID.fromString(claims.getStringClaim("sid")), expires);
        } catch (ParseException | JOSEException | IllegalArgumentException | NullPointerException failure) {
            throw invalid();
        }
    }

    /** 어떤 검사가 실패했는지 노출하지 않는다. */
    private BusinessException invalid() {
        return new BusinessException(CommonErrorCode.AUTH_LOGIN_REQUIRED);
    }
}
