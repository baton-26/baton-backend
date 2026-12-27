package baton.batonback.account.application.command;

import baton.batonback.account.application.port.SocialClient;
import baton.batonback.account.application.port.SocialFlowStore;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.shared.BusinessException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** 인가 요청을 시작한 브라우저와 제공자를 확인한 뒤 로그인 또는 가입 단계로 보낸다. */
@Service
public class SocialLoginService {

    private static final Pattern SECRET = Pattern.compile("[A-Za-z0-9_-]{43}");
    private final Map<String, SocialClient> clients;
    private final SocialFlowStore flows;
    private final SocialMemberLogin members;
    private final SignUpGate signUps;

    /** 같은 제공자의 설정이 둘이면 시작하지 않는다. 제공자가 없는 환경에서는 이메일만 동작한다. */
    SocialLoginService(List<SocialClient> clients, SocialFlowStore flows, SocialMemberLogin members, SignUpGate signUps) {
        this.clients = clients.stream().filter(client -> client.provider() != AuthProvider.EMAIL)
                .collect(Collectors.toUnmodifiableMap(client -> client.provider().name().toLowerCase(Locale.ROOT),
                        Function.identity()));
        this.flows = flows;
        this.members = members;
        this.signUps = signUps;
    }

    /** 브라우저 비밀값은 쿠키로만 주고 제공자 이동 주소에는 넣지 않는다. */
    public Start start(String provider, boolean rememberMe) {
        SocialClient client = client(provider);
        String state = TokenSecrets.random();
        String browser = TokenSecrets.random();
        var proof = new SocialClient.Proof(TokenSecrets.random(), TokenSecrets.random());
        var redirect = client.authorize(state, proof);
        if (!"https".equals(redirect.getScheme()) || redirect.getHost() == null || redirect.getUserInfo() != null) {
            throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_UNAVAILABLE);
        }
        try {
            flows.begin(requestKey(client.provider(), state, browser), new SocialFlowStore.Request(proof, rememberMe));
            return new Start(redirect, browser);
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 일회용 요청을 소비한 뒤 외부 코드를 교환한다. 신규 회원에게는 로그인 권한을 주지 않는다. */
    public Result finish(String provider, String browser, String state, String code, String error) {
        SocialClient client = client(provider);
        try {
            var request = flows.consumeRequest(requestKey(client.provider(), state, browser));
            if ("access_denied".equals(error) && code == null) {
                throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_CANCELLED);
            }
            if (error != null || code == null || code.isBlank()) throw invalid();
            var identity = client.authenticate(state, request.proof(), code);
            if (identity == null || identity.provider() != client.provider()) throw invalid();

            var grant = members.login(identity, request.rememberMe());
            if (grant.isPresent()) return new LoggedIn(grant.get());

            signUps.requireOpen();
            String ticket = TokenSecrets.random();
            flows.prepare(ticketKey(ticket), new SocialFlowStore.Pending(identity, request.rememberMe()));
            return new SignUpRequired(ticket);
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 가입 대기는 한 번만 사용하고, 그 사이 제공자가 비활성화된 경우에는 중단한다. */
    SocialFlowStore.Pending claimSignUp(String ticket) {
        var pending = flows.consumePending(ticketKey(ticket));
        if (pending.identity() == null) throw invalid();
        client(pending.identity().provider().name().toLowerCase(Locale.ROOT));
        return pending;
    }

    /** 요청 경로의 소문자 코드로 명시적으로 활성화한 제공자만 찾는다. */
    private SocialClient client(String provider) {
        SocialClient client = clients.get(provider);
        if (client == null) throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_UNAVAILABLE);
        return client;
    }

    /** 잘못된 브라우저나 경로의 요청은 정상 요청의 검증값도 소모하지 못한다. */
    private static String requestKey(AuthProvider provider, String state, String browser) {
        if (!validSecret(state) || !validSecret(browser)) throw invalid();
        return TokenSecrets.digest(provider.name() + "." + state + "." + browser);
    }

    /** 임시 가입 쿠키 원문은 Redis에 저장하지 않는다. */
    private static String ticketKey(String ticket) {
        if (!validSecret(ticket)) throw invalid();
        return TokenSecrets.digest(ticket);
    }

    /** 서버가 발급한 임의 문자열의 형식만 허용한다. */
    private static boolean validSecret(String value) {
        return value != null && SECRET.matcher(value).matches();
    }

    /** 요청 불일치 원인을 구분하지 않는다. */
    private static BusinessException invalid() {
        return new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
    }

    /** 웹 계층에서 이동 주소와 쿠키를 구분해 전달한다. */
    public record Start(URI location, String browser) {
        /** 인가 주소와 쿠키를 숨긴다. */
        @Override
        public String toString() {
            return "Start[가림]";
        }
    }

    /** 로그인 성공과 추가 정보가 필요한 가입 대기는 서로 다른 응답이다. */
    public sealed interface Result permits LoggedIn, SignUpRequired {}

    /** 기기 기록까지 저장한 회원의 발급 결과다. */
    public record LoggedIn(LoginService.Grant grant) implements Result {}

    /** 회원가입에서만 소비하는 일회용 쿠키다. */
    public record SignUpRequired(String ticket) implements Result {
        /** 임시 쿠키를 로그에 노출하지 않는다. */
        @Override
        public String toString() {
            return "SignUpRequired[가림]";
        }
    }
}
