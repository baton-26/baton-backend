package baton.batonback.academy.api;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** 구인 모듈이 원장 소유의 학원만 사용하고 비공개 학원명은 받지 않게 한다. */
public interface OwnedAcademies {

    /** 소유한 공고를 모집하기 전 원장 회원이 이용 가능한 상태인지 확인한다. */
    void requireRecruiter(UUID owner);

    /** 공고 조회 범위를 결정할 때 사용하는 학원 ID만 반환한다. */
    List<UUID> idsOf(UUID ownerId);

    /** 활성 원장이 운영하며 기존 공개 공고를 유지할 수 있는 학원만 일괄 확인한다. */
    Set<UUID> boardEligible(List<UUID> academyIds);

    /** 모집 자동 중지 알림의 수신자만 찾는다. 학원명과 연락처는 조회하지 않는다. */
    UUID ownerOf(UUID academyId);

    /** 승인된 소유 학원의 원장에게 기본 면접 장소를 표시할 때만 사용한다. */
    String interviewAddress(UUID ownerId, UUID academyId);

    /** 저장이 끝날 때까지 소유 학원의 승인 상태와 학원명 검사 기준을 고정한다. */
    WriteRules forWrite(UUID ownerId, UUID academyId);

    /** 구인 모듈에는 인증 승인 여부와 문구 검사 함수만 내준다. */
    record WriteRules(boolean approved, Predicate<String> containsName) {}
}
