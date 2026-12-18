package baton.batonback;

import baton.batonback.account.application.command.LoginService;
import baton.batonback.account.application.port.LoginStore.Mode;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

/** 테스트 전용 DB에 독립된 계정을 만들고 실제 인증 필터를 끝까지 거친다. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(DataStoreTestConfiguration.class)
public abstract class AuthenticatedApiSupport {

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate db;
    @Autowired protected LoginService service;
    @Autowired private PasswordEncoder encoder;

    protected static final String PASSWORD = "test-password-only";

    /** 운영자도 테스트용 DB에만 만든다. 공개 가입 경로는 사용하지 않는다. */
    protected UUID member(String role) {
        UUID id = UUID.randomUUID();
        String address = address(id);
        db.update("""
                insert into account(id, role, status, email, email_verified_at, info_version, created_at, updated_at)
                values (?, ?, 'ACTIVE', ?, now(), 1, now(), now())
                """, id, role, address);
        db.update("""
                insert into auth_identity(id, account_id, provider, provider_subject, password_hash, verified_at, created_at)
                values (?, ?, 'EMAIL', ?, ?, now(), now())
                """, UUID.randomUUID(), id, address, encoder.encode(PASSWORD));
        return id;
    }

    /** 실제 메일을 받을 수 없는 주소만 쓴다. */
    protected String address(UUID id) {
        return id + "@example.invalid";
    }

    /** 쿠키가 없는 앱 클라이언트의 인증 헤더다. */
    protected String bearer(UUID id) {
        return "Bearer " + service.login(address(id), PASSWORD, Mode.APP).access();
    }
}
