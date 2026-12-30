package baton.batonback.account.infrastructure.persistence;

import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.AccountStatus;
import baton.batonback.account.domain.account.InstructorContact;
import baton.batonback.account.domain.account.NotificationSettings;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code account} 테이블의 한 줄, 곧 회원 한 명이다.
 *
 * <p>테이블의 모든 칸을 적어 둔다. 시작할 때 엔티티와 테이블이 같은지 검사하기 때문에
 * 칸 이름이나 타입이 어긋나면 바로 드러난다. 값을 읽고 바꾸는 메서드는 필요한 기능을 만들 때 더한다.
 */
@Entity
@Table(name = "account")
@Getter(AccessLevel.PACKAGE)
public class AccountJpaEntity {

    /** 회원 ID */
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** 회원 역할 */
    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false)
    private AccountRole role;

    /** 이용 상태 */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private AccountStatus status;

    /** 성명. 가입할 때는 비어 있다. */
    @Column(name = "name")
    private String name;

    /** 연락처. 가입할 때는 비어 있다. */
    @Column(name = "phone")
    private String phone;

    /** 연락처 인증 시각 */
    @Column(name = "phone_verified_at")
    private Instant phoneVerifiedAt;

    /** 알림을 받는 이메일 */
    @Column(name = "email")
    private String email;

    /** 이메일 확인 시각 */
    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    /** 새 추천 알림 수신 여부 */
    @Column(name = "notify_new_match", nullable = false)
    private boolean notifyNewMatch;

    /** 면접 일정 변경 알림 수신 여부 */
    @Column(name = "notify_interview_change", nullable = false)
    private boolean notifyInterviewChange;

    /** 이메일 알림 수신 여부 */
    @Column(name = "notify_email", nullable = false)
    private boolean notifyEmail;

    /** 개인정보 버전. 상대에게 공개되는 정보를 바꿀 때 올리는 업무용 값이다. */
    @Column(name = "info_version", nullable = false)
    private int infoVersion;

    /** 잠금 버전. 저장할 때마다 JPA가 1씩 올리고, 읽었을 때와 다르면 저장을 거절한다(낙관적 잠금). */
    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    /** 가입 시각 */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** 변경 시각 */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 탈퇴 시각 */
    @Column(name = "withdrawn_at")
    private Instant withdrawnAt;

    /** 개인정보 삭제 시각 */
    @Column(name = "erased_at")
    private Instant erasedAt;

    /** JPA가 조회 결과를 담을 때 쓰는 생성자다. 코드에서 직접 부르지 않는다. */
    protected AccountJpaEntity() {
    }

    /** 화면과 변경 요청에서 공통으로 쓰는 이메일 알림 선택과 잠금 버전이다. */
    NotificationSettings notificationSettings() {
        return new NotificationSettings(rowVersion, notifyEmail, notifyNewMatch, notifyInterviewChange);
    }

    /** 이메일 수신 설정 변경은 상대에게 공개하는 개인정보 버전에 영향을 주지 않는다. */
    void updateNotificationSettings(NotificationSettings requested, Instant at) {
        notifyEmail = requested.email();
        notifyNewMatch = requested.recommendations();
        notifyInterviewChange = requested.interviews();
        updatedAt = at;
    }

    /** 이용 상태 전환은 개인정보 버전과 비밀번호 버전을 변경하지 않는다. */
    void updateStatus(AccountStatus next, Instant at) {
        status = next;
        if (next == AccountStatus.WITHDRAWN && withdrawnAt == null) withdrawnAt = at;
        updatedAt = at;
    }

    /** 다른 업무의 참조용 회원 번호는 보존하고 연락처와 발송 자격을 없앤다. */
    void erase(Instant at) {
        if (status != AccountStatus.WITHDRAWN) throw new IllegalStateException("탈퇴한 회원만 파기할 수 있습니다.");
        if (erasedAt != null) return;
        name = null;
        phone = null;
        phoneVerifiedAt = null;
        email = null;
        emailVerifiedAt = null;
        notifyNewMatch = false;
        notifyInterviewChange = false;
        notifyEmail = false;
        infoVersion++;
        updatedAt = at;
        erasedAt = at;
    }

    /** 정보 변경 결과를 옮기고 번호가 달라진 경우에만 이전 인증 시각을 지운다. */
    void updateContact(InstructorContact contact, Instant now) {
        if (!java.util.Objects.equals(phone, contact.phone())) phoneVerifiedAt = null;
        name = contact.name();
        phone = contact.phone();
        infoVersion = contact.infoVersion();
        updatedAt = now;
    }

    /** 확인된 알림 주소와 시각을 함께 바꾼다. 수신 설정은 그대로 둔다. */
    void updateNotificationEmail(String email, Instant now) {
        this.email = email;
        updateEmailVerification(now, now);
    }

    /** 관리 중인 회원의 이메일 확인 정보만 동기화하고 다른 프로필 정보는 유지한다. */
    void updateEmailVerification(Instant emailVerifiedAt, Instant updatedAt) {
        this.emailVerifiedAt = emailVerifiedAt;
        this.updatedAt = updatedAt;
    }

    /**
     * 새 회원을 저장할 줄을 만든다. 여기에 없는 칸(성명, 연락처, 탈퇴 시각 등)은 비워 둔다.
     *
     * @param id 회원 ID
     * @param role 회원 역할
     * @param status 이용 상태
     * @param email 알림을 받는 이메일
     * @param emailVerifiedAt 이메일 확인 시각
     * @param notifyNewMatch 새 추천 알림 수신 여부
     * @param notifyInterviewChange 면접 일정 변경 알림 수신 여부
     * @param notifyEmail 이메일 알림 수신 여부
     * @param infoVersion 개인정보 버전
     * @param createdAt 가입 시각
     * @param updatedAt 변경 시각
     */
    AccountJpaEntity(UUID id, AccountRole role, AccountStatus status, String email, Instant emailVerifiedAt,
            boolean notifyNewMatch, boolean notifyInterviewChange, boolean notifyEmail, int infoVersion,
            Instant createdAt, Instant updatedAt) {
        this.id = id;
        this.role = role;
        this.status = status;
        this.email = email;
        this.emailVerifiedAt = emailVerifiedAt;
        this.notifyNewMatch = notifyNewMatch;
        this.notifyInterviewChange = notifyInterviewChange;
        this.notifyEmail = notifyEmail;
        this.infoVersion = infoVersion;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }
}
