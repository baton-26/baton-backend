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

/** 서버가 보관한 요청 목적과 브라우저·제공자를 확인해 로그인, 가입 또는 탈퇴 확인으로 보낸다. */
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
        return begin(client(provider), rememberMe, null);
    }

    /** 탈퇴용 제공자는 현재 계정의 로그인 수단에서만 선택한다. */
    Start startWithdrawal(AuthProvider provider, String binding) {
        return begin(client(provider.name().toLowerCase(Locale.ROOT)), false, binding);
    }

    /** 브라우저와 제공자를 묶고 인증 목적은 서버에만 보관한다. */
    private Start begin(SocialClient client, boolean rememberMe, String binding) {
        String state = TokenSecrets.random();
        String browser = TokenSecrets.random();
        var proof = new SocialClient.Proof(TokenSecrets.random(), TokenSecrets.random());
        var redirect = binding == null ? client.authorize(state, proof) : client.authorizeWithdrawal(state, proof);
        if (!"https".equals(redirect.getScheme()) || redirect.getHost() == null || redirect.getUserInfo() != null) {
            throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_UNAVAILABLE);
        }
        try {
            var request = new SocialFlowStore.Request(proof, rememberMe, binding);
            flows.begin(requestKey(client.provider(), state, browser), request);
            return new Start(redirect, browser);
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 로그인 코드는 즉시 교환하고 탈퇴 코드는 같은 기기의 최종 확인까지 기다린다. */
    public Result finish(String provider, String browser, String state, String code, String error) {
        SocialClient client = client(provider);
        try {
            var request = flows.consumeRequest(requestKey(client.provider(), state, browser));
            if ("access_denied".equals(error) && code == null) {
                throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_CANCELLED);
            }
            if (error != null || code == null || code.isBlank() || code.length() > 4096) throw invalid();
            // 복귀 GET으로 회원을 탈퇴시키거나 다른 소셜 계정으로 로그인시키지 않는다.
            if (request.withdrawalBinding() != null) {
                String ticket = TokenSecrets.random();
                flows.prepareWithdrawal(withdrawalKey(request.withdrawalBinding(), ticket),
                        new SocialFlowStore.Withdrawal(client.provider(), state, request.proof(), code));
                return new WithdrawalPending(ticket);
            }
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

    /** 다른 기기나 로그인·가입용 쿠키로는 탈퇴 전용 코드를 꺼낼 수 없다. */
    SocialClient.Reauthentication reauthenticate(String binding, String ticket) {
        try {
            var pending = flows.consumeWithdrawal(withdrawalKey(binding, ticket));
            var client = client(pending.provider().name().toLowerCase(Locale.ROOT));
            var result = client.reauthenticate(pending.state(), pending.proof(), pending.code());
            if (result.identity().provider() != client.provider()) throw invalid();
            return result;
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 로그인 기기와 일회용 브라우저 쿠키를 결합한다. Redis에 원문은 남기지 않는다. */
    private static String withdrawalKey(String binding, String ticket) {
        if (!validSecret(binding) || !validSecret(ticket)) throw invalid();
        return TokenSecrets.digest(binding + "." + ticket);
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

    /** 로그인과 가입, 탈퇴 확인은 서로 바꿔 쓸 수 없다. */
    public sealed interface Result permits LoggedIn, SignUpRequired, WithdrawalPending {}

    /** 같은 기기의 최종 확인에만 쓰는 임시 쿠키다. */
    public record WithdrawalPending(String ticket) implements Result {
        /** 일회용 쿠키를 로그에 노출하지 않는다. */
        @Override
        public String toString() {
            return "WithdrawalPending[가림]";
        }
    }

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
