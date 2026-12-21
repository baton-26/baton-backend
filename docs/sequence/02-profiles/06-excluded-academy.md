# 제외할 학원 등록과 삭제

[시퀀스 문서 목차](../README.md)

강사가 자기 프로필을 보이고 싶지 않은 학원을 등록하는 구현 계획입니다. 지금 근무하는 학원처럼 구직 사실을 알리고 싶지 않은 곳을 막기 위한 기능입니다. 등록하면 그 학원과는 서로 추천하지 않고, 진행 중이던 추천과 면접도 함께 끝납니다.

<!-- rendered-sequence -->
![제외할 학원 등록과 삭제](./images/06-excluded-academy.svg)

[그림 크게 보기](./images/06-excluded-academy.svg)

1. 강사는 학원 이름(필수), 학원이 있는 지역(시·군·구, 필수), 전화번호(선택)를 입력해 제외할 학원을 추가하거나 등록한 항목을 삭제합니다. 여러 곳을 등록할 수 있습니다. 추가하기 전에 화면은 "이 학원과 진행 중인 추천과 면접이 있으면 함께 종료돼요"라고 안내만 합니다. 면접을 유지할지는 묻지 않고, 어떤 매칭이 끝나는지도 미리 보여 주지 않습니다.
2. 백엔드는 본인 프로필인지 확인하고 비교용 값을 만듭니다. 이름은 공백·기호와 끝의 "학원"·"교습소"를 떼어 내고, 전화번호는 숫자만 남깁니다.
3. 입력한 값과 비교용 값을 저장하고, 같은 트랜잭션에서 이 강사의 진행 중인 매칭 가운데 제외 대상 학원의 것을 찾아 끝냅니다.
   - 응답 중인 추천은 강사의 거절과 같은 값으로 기록하고 회차와 매칭을 즉시 닫습니다. 학원에는 일반 종료 결과만 알립니다. 커밋 직후 다른 후보를 찾습니다.
   - 일정 조율 중이거나 확정 후 시작 전인 면접: 면접을 취소하고 매칭을 닫으며 공개 동의를 종료합니다. 학원에는 [면접 취소](../05-interviews/04-reschedule-cancel.md)와 같은 알림을 보냅니다.
   - 확정 시각에 면접이 시작됐거나 이미 진행했으면 기록을 보존하고 양측 동의를 종료합니다. 이후 채용 결과는 [결과 기록](../05-interviews/09-hiring-result.md)과 [강사 확인·이의 처리](../05-interviews/09b-hiring-confirm.md)를 따르며 개인정보는 다시 공개하지 않습니다.
4. 강사가 등록한 목록만 돌려줍니다. 일치하는 학원이 있었는지와 그 학원이 가입했는지는 어떤 형태로도 알려 주지 않습니다. 끝난 매칭은 강사 화면에 일반 종료 문구로만 보입니다.
5. 이후 추천을 만들 때 대조합니다. 이름과 지역이 모두 같거나, 전화번호가 학원의 담당자 연락처와 같으면 그 학원의 공고를 강사에게 추천하지 않고 강사 프로필도 그 학원에 추천하지 않습니다. 서버 자동 추천과 운영자 직접 추천 모두에 적용합니다.

관련 테이블: `instructor_excluded_academy`, `instructor_profile`, `region`. 대조하고 매칭을 끝낼 때 쓰는 테이블: `academy`(`name_key`, `region_id`, `contact_key`), `job_request`, `match_case`, `match_round`, `interview`, `disclosure_consent`, `progress_event`, `notification`.

설계 메모:

- `instructor_excluded_academy`는 `academy`와 외래 키로 연결하지 않습니다. 연결하면 가입 여부가 드러날 수 있고, 나중에 가입하는 학원도 걸러 내야 하기 때문입니다.
- 식별 기준(2026-12-17 확정): 이름과 지역(시·군·구)이 모두 같은 학원만 제외합니다. 이름이 같은 학원이 다른 지역에도 있을 수 있어(프랜차이즈) 이름만으로는 제외하지 않습니다. 전화번호는 학원의 담당자 연락처(`academy.contact`)와만 비교하며 학원 대표 번호는 따로 받지 않습니다. 같은 강사가 같은 이름·지역을 두 번 등록할 수 없습니다.
- 게시판(2026-12-17 확정): [게시판](../03-jobs/03-job-board.md)·검색·공고 상세·주소 직접 접근에서는 제외한 학원의 공고도 그대로 보여 주고, 제외한 학원의 공고라는 표시도 하지 않습니다. 숨기면 로그인 전 목록과 비교해 어느 공고가 그 학원의 것인지 드러나기 때문입니다. 게시판은 지원 기능이 없는 둘러보기 전용입니다.
- 등록, 매칭 종료, 면접 취소, 공개 동의 종료, 알림 생성은 같은 트랜잭션(모두 성공하거나 모두 취소되는 처리 묶음)입니다. 등록할 때 그 강사의 `instructor_profile` 줄을 먼저 잠가 [추천 생성](../04-matching/01-recommendation-create.md)의 추천 저장과 겹치지 않게 합니다. 매칭을 고칠 때에는 `match_case` 줄을 잠급니다. 이메일 발송과 빈자리 보충은 커밋한 뒤에 합니다.
- 학원에는 제외 사실을 알리지 않고 기존 거절·면접 취소와 같은 방식으로 안내합니다. 실제 사유는 운영자만 보는 진행 이력(`progress_event`의 `EXCLUDED_AUTO_CLOSED`)에 남기고, 공개 동의의 종료 사유는 `ACADEMY_EXCLUDED`로 기록하되 상대 화면에는 구분해 보여 주지 않습니다. 매칭이 끝나는 것을 보고 강사가 상대 학원을 짐작할 가능성은 감수합니다.
- 제외를 삭제(해제)하면 일반 추천 규칙에 따라 다시 추천될 수 있습니다. 끝난 매칭과 취소된 면접은 되살리지 않습니다.
- 학원이 나중에 이름·지역·담당자 연락처를 바꿔 제외 대상이 되어도 같은 처리를 합니다. 이미 잡힌 면접도 취소합니다([학원 정보 저장](01-academy-draft.md)).
- 회원 간 차단([상대 회원 차단](../07-safety/01-account-block.md))과는 역할이 다르며 따로 둡니다.
- 제외할 학원 목록은 강사 본인과 추천 대조 처리만 읽습니다. 원장과 다른 강사에게는 어떤 화면에서도 보여 주지 않습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor instructorUser as 강사
    participant webApp as 웹 화면
    participant backend as 바톤 백엔드
    participant postgres as PostgreSQL
    instructorUser->>webApp: 제외할 학원 이름과 지역 및 전화번호 입력 후 추가
    webApp->>backend: 추가 또는 삭제 요청 전달
    backend->>postgres: 본인 계정과 프로필 확인
    postgres-->>backend: 프로필과 현재 등록 목록
    backend->>backend: 비교용 이름과 전화번호 만들기
    alt 추가
        backend->>postgres: 제외할 학원 저장
        backend->>postgres: 일치하는 학원과 진행 중인 매칭 잠금 조회
        postgres-->>backend: 끝낼 매칭 목록
        backend->>postgres: 응답 중은 즉시 종료, 예정 면접은 취소
        backend->>postgres: 진행한 면접 보존 및 동의 종료·이력·알림 저장
        postgres-->>backend: 커밋 완료
        backend->>backend: 추천 자리가 비면 다른 후보 탐색
    else 삭제
        backend->>postgres: 제외할 학원 삭제
        postgres-->>backend: 삭제 완료
    end
    backend-->>webApp: 내가 등록한 목록만 반환
    webApp-->>instructorUser: 등록 결과 표시
```

</details>
