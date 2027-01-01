package baton.batonback.matching.domain.matchcase;

import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import baton.batonback.matching.domain.policy.ResponseWindow;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 공고와 강사 한 쌍의 매칭이다. 추천, 응답, 면접 조율과 종료를 한 곳에서 판단한다. */
public record MatchCase(UUID id, UUID jobId, UUID owner, UUID instructor, int number, State state,
        int lastRound, Instant createdAt) {

    /** 면접 의사 확인부터 종료까지의 상태다. */
    public enum State { RESPONDING, INTERVIEWING, CLOSED }

    /** 본인이 선택할 수 있는 면접 의사다. */
    public enum Intent { WANT, DECLINE }

    /** 저장할 변화다. 재전송은 이력과 알림을 다시 만들지 않는다. */
    public enum Action { WAITING, MATCHED, DECLINED, EXPIRED, EXCLUDED, CANCELLED, REPLAY }

    /** 자동 만료에는 응답자가 없으며 at은 작업 시각이 아닌 원래 만료 시각이다. */
    public record Change(Action action, State state, UUID actor, Intent intent, Instant at) {}

    /** 매칭 잠금 뒤 읽은 최신 회차다. 응답 판단에 익명 조건 사본 전체는 필요하지 않다. */
    public record Current(MatchCase match, UUID roundId, Instant sentAt, Instant expiresAt,
            Intent ownerIntent, Intent instructorIntent, Instant closedAt, Hiring hiring,
            boolean roundMatched, String closeReason) {

        /** 결과가 아직 없으면 면접 단계로 처리한다. */
        public Hiring.Outcome hiringOutcome() {
            return hiring.outcome();
        }

        /** 성사된 추천 회차의 진행 기록을 확인하고 그 매칭의 보고만 작성한다. */
        public Hiring report(InterviewSchedule schedule, Hiring.Report input, UUID actor, Instant now, Duration period) {
            requireMatched();
            if (!schedule.held() || !schedule.hasConfirmedSlot()) {
                throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            }
            return hiring.report(input, actor, now, period);
        }

        /** 로그인한 당사자의 응답만 고른다. */
        public Intent choice(UUID member) {
            if (match.owner.equals(member)) return ownerIntent;
            if (match.instructor.equals(member)) return instructorIntent;
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }

        /** 현재 회차의 양측 희망을 확인한 매칭에서만 원장이 면접 일정을 제시한다. */
        public InterviewSchedule propose(InterviewSchedule schedule, int version, List<InterviewSchedule.Time> times,
                String venue, Instant now) {
            requireMatched();
            return schedule.propose(version, times, venue, now);
        }

        /** 강사의 선택은 해당 후보에 대한 강사 본인의 일정 확인이다. */
        public InterviewSchedule select(InterviewSchedule schedule, int version, UUID slot, Instant now) {
            requireMatched();
            return schedule.select(version, slot, now);
        }

        /** 매칭이 유효한 경우 원장이 강사의 선택을 최종 확인한다. */
        public InterviewSchedule confirm(InterviewSchedule schedule, int version, UUID slot, Instant now) {
            requireMatched();
            return schedule.confirm(version, slot, now);
        }

        /** 선택할 시간이 없으면 원장이 새로 제시할 수 있게 한다. */
        public InterviewSchedule requestOthers(InterviewSchedule schedule, int version, Instant now) {
            requireMatched();
            return schedule.requestOthers(version, now);
        }

        /** 회원 간 연결 제한으로 시작 전 면접만 자동 취소한다. */
        public boolean cancellable(InterviewSchedule schedule, Instant now) {
            return matched() && hiringOutcome() == null && schedule != null && schedule.canCancel(now);
        }

        /** 현재 성사된 매칭에서만 기존 선택이나 확정 일정을 해제한다. */
        public InterviewSchedule reschedule(InterviewSchedule schedule, InterviewSchedule.Seen seen, Instant now) {
            requireMatched();
            if (hiringOutcome() != null) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            return schedule.reschedule(seen, now);
        }

        /** 당사자가 취소할 때도 최신 면접의 진행 상태를 검사한다. */
        public InterviewSchedule cancel(InterviewSchedule schedule, InterviewSchedule.Seen seen, Instant now) {
            requireMatched();
            if (hiringOutcome() != null) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            return schedule.cancel(seen, now);
        }

        /** 현재 성사된 확정 일정과 양쪽 확인이 있어야 한다. 채용 이의 검토 중에는 공개하지 않는다. */
        public void requireDisclosure(InterviewSchedule schedule) {
            requireMatched();
            if (hiringOutcome() == Hiring.Outcome.UNDER_REVIEW || !"CONFIRMED".equals(schedule.state())
                    || !schedule.hasConfirmedSlot()) {
                throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            }
        }

        /** 미진행 후 재조율은 시작 전 일정 변경과 구분한다. */
        public InterviewSchedule attend(InterviewSchedule schedule, Attendance attendance, Instant now) {
            requireMatched();
            if (hiringOutcome() != null) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            return schedule.recordAttendance(attendance, now);
        }

        /** 상태 조회와 원문 열람이 같은 성사 회차·동의·결과·기한을 대조한다. 재동의는 허용하지 않는다. */
        public Disclosure.Reading forReading(Disclosure.Schedule schedule, Disclosure disclosure,
                Disclosure.Side side, boolean complete, Instant now) {
            requireReadingTarget(schedule, disclosure);
            // 이의 심사 후 채용으로 결정되어도 당시 동의를 복구하지 않는다.
            if (hiring.disputedAt() != null || hiringOutcome() == Hiring.Outcome.UNDER_REVIEW
                    || hiringOutcome() == Hiring.Outcome.NOT_HIRED) return Disclosure.Reading.ended();
            var until = MatchPrivacy.contactUntil(hiring, now);
            if (until != null && !now.isBefore(until)) return Disclosure.Reading.ended();
            var consent = disclosure.status(side);
            boolean allowed = consent.bothConsented() && complete;
            return new Disclosure.Reading(consent, allowed, allowed ? until : null);
        }

        /** 확정 전 일정의 기존 충돌 응답을 유지하고 취소·교체된 회차는 숨긴다. */
        private void requireReadingTarget(Disclosure.Schedule schedule, Disclosure disclosure) {
            if (!successfulRound() || !match.id().equals(disclosure.caseId())
                    || schedule.version() != disclosure.scheduleVersion()) {
                throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
            }
            if (matched() && "SCHEDULING".equals(schedule.state())) {
                throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            }
            if (matched() && "CONFIRMED".equals(schedule.state())) {
                if (schedule.confirmedSlot() == null || hiringOutcome() != null) {
                    throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
                }
            } else if (!schedule.held() || !hasInterviewResult()) {
                throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
            }
            if (schedule.confirmedSlot() == null || !schedule.confirmedSlot().equals(disclosure.slotId())) {
                throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
            }
        }

        /** 진행 기록 후의 결과 대기와 실제 확정된 채용·미채용만 결과 화면에 속한다. */
        private boolean hasInterviewResult() {
            if (matched()) return true;
            if (match.state != State.CLOSED) return false;
            if ("NOT_HIRED".equals(closeReason)) return hiringOutcome() == Hiring.Outcome.NOT_HIRED;
            return "HIRED".equals(closeReason) && hiringOutcome() == Hiring.Outcome.HIRED && hiring.confirmedAt() != null;
        }

        /** 확정 후보와 두 계정, 해당 학원의 정보 버전을 같은 매칭에 묶는다. */
        public Disclosure disclosure(InterviewSchedule schedule, int ownerVersion, int instructorVersion,
                int academyVersion, List<Disclosure.Consent> active) {
            requireDisclosure(schedule);
            return new Disclosure(match.id(), schedule.version(), schedule.selectedSlotId(), ownerVersion,
                    instructorVersion, academyVersion, List.copyOf(active));
        }

        /** 면접 전 장소 변경은 양측이 확인한 시간 자체를 바꾸지 않는다. */
        public InterviewSchedule relocate(InterviewSchedule schedule, int version, UUID slot, String venue, Instant now) {
            requireDisclosure(schedule);
            if (hiringOutcome() != null) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            return schedule.relocate(version, slot, venue, now);
        }

        /** 과거의 면접이 남아 있어도 최신 추천이 성사된 경우만 허용한다. */
        public void requireMatched() {
            if (!matched()) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }

        /** 예전에 성사됐던 면접이 새 추천 회차에 섞이지 않도록 최신 응답도 대조한다. */
        public boolean matched() {
            return match.state == State.INTERVIEWING && successfulRound();
        }

        /** 매칭 종료 후에도 최신 추천에서 양쪽 모두 면접을 희망했는지 확인한다. */
        private boolean successfulRound() {
            return roundMatched && closedAt != null && ownerIntent == Intent.WANT && instructorIntent == Intent.WANT;
        }

        /** 대체 회차는 진행 중인 매칭에만 만들며 직전 응답의 재사용은 변경자의 희망으로 제한한다. */
        public Reconfirmation reconfirm(Side side, int jobVersion, int instructorVersion, AnonymousSnapshot snapshot,
                Grade grade, ResponseWindow window) {
            if (!open() || !window.sentAt().isBefore(expiresAt)) {
                throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            }
            var round = new Round(UUID.randomUUID(), match.lastRound + 1, jobVersion, instructorVersion,
                    snapshot, grade, window);
            var changer = side == Side.OWNER ? match.owner : match.instructor;
            return new Reconfirmation(roundId, new Recommendation(match, round), side, choice(changer) == Intent.WANT);
        }

        /** 열린 최신 회차만 응답·만료 처리할 수 있다. */
        public boolean open() {
            return match.state == State.RESPONDING && closedAt == null;
        }

        /** 기한 정각부터는 미응답을 확정한다. 닫힌 회차를 다시 종료하지 않는다. */
        public boolean due(Instant now) {
            return open() && !now.isBefore(expiresAt) && (ownerIntent == null || instructorIntent == null);
        }

        /** 지연된 실행으로 재추천 대기가 길어지지 않게 양쪽 종료 시각을 기한으로 맞춘다. */
        public Change expire(Instant now) {
            if (!due(now)) throw new IllegalStateException("만료할 수 있는 회차가 아닙니다.");
            return new Change(Action.EXPIRED, State.CLOSED, null, null, expiresAt);
        }

        /** 학원 제외는 응답 중이면 거절, 면접 시작 전이면 취소다. 이미 기한이 지났다면 만료가 우선한다. */
        public Change exclude(Instant now) {
            if (due(now)) return expire(now);
            if (open()) return new Change(Action.EXCLUDED, State.CLOSED, match.instructor, Intent.DECLINE, now);
            if (match.state == State.INTERVIEWING) return new Change(Action.CANCELLED, State.CLOSED, null, null, now);
            throw new IllegalStateException("종료한 매칭입니다.");
        }

        /** 상대가 답하기 전까지 희망을 거절로 바꿀 수 있다. 이미 성사된 면접은 이 요청으로 취소하지 않는다. */
        public Change respond(UUID requestedRound, UUID member, Intent intent, Instant now) {
            Intent mine = choice(member);
            if (!roundId.equals(requestedRound)) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            if (due(now)) return expire(now);
            if (mine == intent) return new Change(Action.REPLAY, match.state, member, intent, now);
            if (!open() || !now.isBefore(expiresAt)) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);

            Intent other = match.owner.equals(member) ? instructorIntent : ownerIntent;
            if (mine != null && !(mine == Intent.WANT && intent == Intent.DECLINE && other == null)) {
                throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
            }
            if (intent == Intent.DECLINE) return new Change(Action.DECLINED, State.CLOSED, member, intent, now);
            if (other == Intent.WANT) return new Change(Action.MATCHED, State.INTERVIEWING, member, intent, now);
            return new Change(Action.WAITING, State.RESPONDING, member, intent, now);
        }
    }

    /** 새 회차에서만 쓰는 전송 정보다. 이전 회차의 사본과 응답은 변경하지 않는다. */
    public record Round(UUID id, int sequence, int jobVersion, int instructorVersion,
            AnonymousSnapshot snapshot, Grade grade, ResponseWindow window) {}

    /** 한 번에 저장할 매칭과 신규 회차다. */
    public record Recommendation(MatchCase match, Round round) {}

    /** 정보 변경은 그 정보를 제공하는 당사자의 동의만 끝낸다. 나머지 사유는 양측에 적용한다. */
    public List<Disclosure.Consent> ending(List<Disclosure.Consent> active, Disclosure.End reason, UUID actor) {
        return active.stream().filter(c -> c.caseId().equals(id))
                .filter(c -> reason != Disclosure.End.INFO_CHANGED
                        || actor.equals(c.side() == Disclosure.Side.OWNER ? owner : instructor))
                .toList();
    }

    /** 처음 추천하는 조합에는 새 매칭 ID와 익명 번호를 부여한다. */
    public static MatchCase begin(UUID job, UUID owner, UUID instructor, int number, Instant now) {
        return new MatchCase(UUID.randomUUID(), job, owner, instructor, number, State.RESPONDING, 0, now);
    }

    /** 신규 또는 재추천 가능한 종료 건만 응답 대기로 전환한다. */
    public Recommendation recommend(int jobVersion, int instructorVersion, AnonymousSnapshot snapshot,
            Grade grade, ResponseWindow window) {
        if (lastRound > 0 && state != State.CLOSED) {
            throw new IllegalStateException("이미 진행 중인 매칭입니다.");
        }
        var next = new MatchCase(id, jobId, owner, instructor, number, State.RESPONDING, lastRound + 1, createdAt);
        return new Recommendation(next, new Round(UUID.randomUUID(), next.lastRound(), jobVersion,
                instructorVersion, snapshot, grade, window));
    }

    /** 재확인 요청에서 조건을 수정한 쪽이다. */
    public enum Side { OWNER, INSTRUCTOR }

    /** 대체할 회차와 변경자가 이미 표시한 희망을 원자적으로 인계한다. */
    public record Reconfirmation(UUID previous, Recommendation next, Side side, boolean retainWant) {}
}
