# 강사 구직 시작과 중지

[시퀀스 문서 목차](../README.md)

강사가 새 추천을 받을지 결정하는 구현 계획입니다. 로그인 가능 여부와 구직 상태는 별개입니다.

<!-- rendered-sequence -->
![강사 구직 시작과 중지](./images/05-job-search-status.svg)

[그림 크게 보기](./images/05-job-search-status.svg)

1. 강사는 구직 시작이나 중지를 선택합니다. 구직을 중지해도 계정이 삭제되거나 자동 로그아웃되는 것은 아닙니다.
2. 백엔드는 본인 요청인지 검사합니다. 시작할 때에는 계정 이용 상태와 필수 프로필·희망 조건을 충족하는지도 확인합니다.
3. `instructor_profile.search_status`를 변경합니다. 구직 중지 상태인 강사는 새 추천 대상에서 제외합니다.
4. 이미 진행 중인 추천·면접을 구직 중지만으로 자동 취소하지 않습니다. 기존 건의 거절·취소는 해당 기능에서 따로 처리합니다.

관련 테이블: `account`, `instructor_profile`, `instructor_subject_grade`, `instructor_region`, `instructor_slot`. 계정 이용 상태(정지·탈퇴)는 `instructor`가 `account_sanction`을 직접 읽지 않고 `account.api`로 확인합니다([정지 확인 기준](../01-auth/05-session-request.md)).

설계 메모:

- 구직 시작에는 과목·담당 대상, 경력(신입 0개월 포함), 지역, 시간표, 수업 형태, 근무 기간, 시작일 또는 협의, 한 단위 이상의 최소 급여와 다섯 조건별 협의 여부가 필요합니다. 첫 버전에서는 문자 인증을 하지 않으므로 연락처 인증을 조건으로 삼지 않습니다. 이력서는 현재 정책 재논의 중이며 필수 조건으로 가정하지 않습니다.
- 구직 중에 필수 조건을 비우는 수정은 거절합니다. 먼저 구직을 중지한 뒤 불완전한 초안을 저장할 수 있습니다. 추천을 만들 때에도 현재 유효성을 검사해야 합니다.
- 구직 중지와 새 추천 생성이 동시에 일어날 수 있으므로 추천을 저장하는 시점에도 상태를 재확인합니다.
- 화면에서는 "구직 중"만 확인했습니다. 중지 상태의 이름과 문구는 디자인에서 정합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor instructorUser as 강사
    participant webApp as 웹 화면
    participant backend as 바톤 백엔드
    participant postgres as PostgreSQL
    instructorUser->>webApp: 구직 시작 또는 중지 선택
    webApp->>backend: 구직 상태 변경 요청
    backend->>postgres: 본인 계정과 프로필 및 현재 상태 조회
    postgres-->>backend: 계정 상태와 프로필 완성 정보
    backend->>backend: 변경 권한과 시작 시 필수 조건 검사
    backend->>postgres: 구직 상태 변경 저장
    postgres-->>backend: 변경 완료
    backend-->>webApp: 현재 구직 상태 반환
    webApp-->>instructorUser: 새 추천 수신 가능 여부 표시
```

</details>
