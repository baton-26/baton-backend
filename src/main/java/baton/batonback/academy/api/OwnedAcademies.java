package baton.batonback.academy.api;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** 구인 모듈이 원장 소유의 학원만 사용하고 비공개 학원명은 받지 않게 한다. */
public interface OwnedAcademies {

    /** 공고 조회 범위를 결정할 때 사용하는 학원 ID만 반환한다. */
    List<UUID> idsOf(UUID ownerId);

    /** 저장할 학원의 소유권을 확인하고 작성 문구에 학원명이 포함됐는지 검사할 함수를 준다. */
    Predicate<String> nameCheckForWrite(UUID ownerId, UUID academyId);
}
