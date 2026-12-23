package baton.batonback.safety.infrastructure.persistence;

import baton.batonback.safety.domain.AccountBlock;
import baton.batonback.safety.domain.BlockRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 차단 목록과 해제 요청은 항상 로그인한 회원 번호로 범위를 제한한다. */
@Repository
@RequiredArgsConstructor
class JpaBlocks implements BlockRepository {

    private final EntityManager em;

    /** 차단을 시작한 방향이 같은 유효 기록만 중복으로 취급한다. */
    @Override
    public Optional<AccountBlock> active(UUID member, UUID peer) {
        return Optional.ofNullable(em.createQuery("""
                select b from BlockJpaEntity b where b.blockerId=:member and b.blockedId=:peer and b.endedAt is null
                """, BlockJpaEntity.class).setParameter("member", member).setParameter("peer", peer)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull()).map(this::read);
    }

    /** 동시에 들어온 해제는 한 번만 반영한다. */
    @Override
    public Optional<AccountBlock> lock(UUID member, UUID id) {
        return Optional.ofNullable(em.createQuery("""
                select b from BlockJpaEntity b where b.blockerId=:member and b.id=:id
                """, BlockJpaEntity.class).setParameter("member", member).setParameter("id", id)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull()).map(this::read);
    }

    /** 커서로 쓴 행이 해제되어도 해당 시각과 번호 뒤의 목록을 이어 읽는다. */
    @Override
    public List<AccountBlock> list(UUID member, UUID cursor, int limit) {
        String after = cursor == null ? "" : """
                and exists (select k.id from BlockJpaEntity k where k.id=:cursor and k.blockerId=:member
                    and (b.startedAt < k.startedAt or b.startedAt = k.startedAt and b.id < k.id))
                """;
        var query = em.createQuery("""
                select b from BlockJpaEntity b where b.blockerId=:member and b.endedAt is null
                """ + after + " order by b.startedAt desc, b.id desc", BlockJpaEntity.class)
                .setParameter("member", member).setMaxResults(limit);
        if (cursor != null) query.setParameter("cursor", cursor);
        return query.getResultList().stream().map(this::read).toList();
    }

    /** 회원 번호를 포함하는 저장 모델은 응답으로 내보내지 않는다. */
    private AccountBlock read(BlockJpaEntity row) {
        return new AccountBlock(row.id, row.blockerId, row.blockedId, row.startedAt, row.endedAt);
    }

    /** 방향마다 활성 기록을 하나만 두는 부분 고유 인덱스가 최종 검증한다. */
    @Override
    public void insert(AccountBlock block) {
        var row = new BlockJpaEntity();
        row.id = block.id();
        row.blockerId = block.blocker();
        row.blockedId = block.blocked();
        row.startedAt = block.startedAt();
        em.persist(row);
    }

    /** 잠금으로 확보한 동일한 행의 해제 시각만 변경한다. */
    @Override
    public void end(AccountBlock block) {
        em.find(BlockJpaEntity.class, block.id()).endedAt = block.endedAt();
    }
}
