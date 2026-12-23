package baton.batonback.safety.application.command;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.BlockMatches;
import baton.batonback.safety.domain.AccountBlock;
import baton.batonback.safety.domain.BlockRepository;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 차단과 매칭 정리, 감사 기록을 함께 저장한다. */
@Service
@RequiredArgsConstructor
public class AccountBlocks {

    private final BlockRepository blocks;
    private final BlockMatches matches;
    private final AuditTrail audit;
    private final Clock clock;

    /** 상대의 회원 번호와 학원 이름을 제공하지 않는다. */
    public record Item(UUID blockId, Instant startedAt) {

        /** 해제에는 이 차단 기록의 번호만 사용한다. */
        static Item from(AccountBlock block) {
            return new Item(block.id(), block.startedAt());
        }
    }

    /** 미리보기와 실제 저장 사이 변경은 등록할 때 다시 검사한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BlockMatches.Impact preview(CurrentUser user, UUID matchId) {
        return matches.preview(matches.participants(user, matchId));
    }

    /** 다른 공고를 통해 같은 상대를 다시 지정해도 차단을 한 번만 저장한다. */
    @Transactional
    public Item block(CurrentUser user, UUID matchId) {
        var pair = matches.participants(user, matchId);
        matches.lock(pair);
        var peer = pair.other(user.id());
        var existing = blocks.active(user.id(), peer);
        if (existing.isPresent()) return Item.from(existing.get());

        var block = AccountBlock.start(user.id(), peer, clock.instant().truncatedTo(ChronoUnit.MICROS));
        blocks.insert(block);
        matches.end(pair, user.id());
        record(block, AuditTrail.Action.BLOCK);
        return Item.from(block);
    }

    /** 본인이 차단한 내역만 반환한다. */
    @Transactional(readOnly = true)
    public Slice<Item> list(CurrentUser user, UUID cursor, int size) {
        requireParticipant(user);
        var rows = blocks.list(user.id(), cursor, Slice.limit(size)).stream().map(Item::from).toList();
        return Slice.from(rows, size, Item::blockId);
    }

    /** 상대의 차단과 학원 제외에 손대지 않으며 동의·면접도 복원하지 않는다. */
    @Transactional
    public void unblock(CurrentUser user, UUID id) {
        requireParticipant(user);
        var block = blocks.lock(user.id(), id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        if (block.endedAt() != null) return;
        blocks.end(block.end(clock.instant()));
        record(block, AuditTrail.Action.UNBLOCK);
    }

    /** 개인 차단 기능은 원장과 강사만 사용한다. */
    private void requireParticipant(CurrentUser user) {
        if (!"OWNER".equals(user.role()) && !"INSTRUCTOR".equals(user.role())) {
            throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        }
    }

    /** 감사 기록에는 차단 대상의 개인정보를 복제하지 않는다. */
    private void record(AccountBlock block, AuditTrail.Action action) {
        audit.record(new AuditTrail.Event(block.blocker(), AuditTrail.Target.ACCOUNT_BLOCK, block.id(),
                action, AuditTrail.Purpose.MEMBER_SAFETY, AuditTrail.Result.SUCCESS));
    }
}
