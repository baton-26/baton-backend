# 강사 프로필과 희망 조건 저장

[시퀀스 문서 목차](../README.md)

강사가 가르칠 수 있는 분야와 근무 조건을 저장하는 과정입니다. 프로필 저장과 구직 상태 변경은 분리합니다.

<!-- rendered-sequence -->
![강사 프로필과 희망 조건 저장](./images/04-instructor-profile.svg)

[그림 크게 보기](./images/04-instructor-profile.svg)

> 그림의 버전 정보에는 `conditionVersion`과 `updatedAt`이 포함됩니다. 변경 영향이 있으면 미리보기에서 받은 `confirmation`도 전송합니다.

1. 강사는 과목별 담당 대상, 수업 경력, 희망 근무 지역, 요일별 가능 시간, 수업 형태, 희망 기간, 급여 단위와 희망 최소 급여, 시작 가능일, 가능한 수업 외 업무, 조건별 협의 여부를 입력합니다. 월요일 16~20시, 수요일 18~21시처럼 요일별 시간을 다르게 설정할 수 있습니다.
2. [미리보기](../../condition-api.md)와 저장 모두 백엔드는 본인 프로필인지 확인하고 과목별 담당 대상의 조합, 급여 단위와 금액, 요일·시간 구간의 겹침과 선후 관계를 검사합니다. 수업 소개, 일정 추가 안내, 기타 과목명에 연락처나 학원명이 들어 있으면 저장하지 않고 해당 입력란의 오류로 돌려줍니다.
3. 프로필과 과목·지역·시간표를 함께 저장합니다. 중요 조건을 바꿨다면 `condition_version`을 올리고 `condition_changed_at`에 시각을 남기며, 다른 수정과 충돌했는지도 확인합니다.
4. 같은 트랜잭션에서 진행 중인 추천에 반영합니다(이메일 발송만 그 뒤에 합니다). 응답을 받는 중이면 [원장에게 다시 묻고](../04-matching/04-condition-reconfirm.md), 면접이 잡혀 있으면 [규칙에 따라 면접을 유지하거나 취소](../04-matching/05-continue-check.md)합니다. 저장 전에 취소되는 면접과 유지되는 면접을 미리 보여 주고 확인받습니다. 강사가 이미 고른 면접 희망만 유지합니다. 미응답은 그대로 둡니다.
5. 화면에는 저장된 조건과 익명 미리보기를 표시합니다. 저장 버튼을 눌렀다는 이유로 구직을 자동 시작하지 않습니다.

관련 테이블: `instructor_profile`, `instructor_subject_grade`, `instructor_region`, `instructor_slot`, `region`. 진행 중인 추천 반영: `match_case`, `match_round`.

설계 메모:

- 과목은 여러 개를 등록하며 과목마다 담당 대상(초등 저학년·초등 고학년·중1~고3·성인)을 함께 저장합니다. 기타 과목은 한 개만 허용하고 이름은 `other_subject_name`에 직접 입력합니다.
- 희망 기간은 장기 / 단기 / 협의 가능 가운데 하나입니다. 단기이면 종료 가능일을 선택해서 입력할 수 있습니다. 시작 가능일은 `available_from`과 협의 가능 여부(`start_negotiable`)로 저장합니다.
- 조건별 협의 여부는 과목·학년, 희망 지역, 근무 일정, 급여, 수업 외 업무 다섯 항목이며 각각 필수 또는 협의 가능으로 저장합니다.
- MVP 시간표는 반복 요일(1=월~7=일)과 시작·종료 시각만 저장합니다. `instructor_slot`에 저장된 행은 모두 가능한 시간이며 같은 요일의 구간이 겹치지 않아야 합니다. 특정 날짜의 가능·불가 예외와 하루 단위 대타는 지원하지 않습니다.
- 중요 조건은 추천 결과를 바꿀 수 있는 모든 입력입니다: 과목, 담당 대상, 지역, 요일·시간, 기간·시작 가능일, 수업 형태, 급여, 경력, 수업 외 업무, 조건별 필수/협의 여부. 수업 소개나 일정 추가 안내만 고쳤다면 버전과 진행 중인 추천의 응답·기한을 그대로 둡니다. 지나간 추천 회차의 조건 사본은 바꾸지 않습니다.
- 같은 조합의 재추천은 [추천 생성](../04-matching/01-recommendation-create.md) 기준을 따릅니다. 거절 시각 또는 무응답 기한 뒤에 중요 조건이 바뀌면 기본 14일의 대기를 면제하고 추천 자격을 다시 검사합니다. 종료된 회차를 다시 열지 않습니다.
- 희망급여는 단위별 최소 금액을 저장하며 같은 단위의 공고와만 비교합니다.
- [제외할 학원](06-excluded-academy.md)은 프로필 화면에서 함께 입력하지만 저장 흐름과 공개 규칙이 달라 별도 문서로 나눴습니다.
- 수업 경력은 본인이 입력한 값이며 화면에 "경력 미확인"으로 표시합니다. 이력서는 개인정보 공개 문제로 정책을 재논의 중이므로 제출 여부를 프로필 저장이나 구직 활성화 조건으로 삼지 않습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor instructorUser as 강사
    participant webApp as 웹 화면
    participant backend as 바톤 백엔드
    participant postgres as PostgreSQL
    instructorUser->>webApp: 프로필과 요일별 시간 및 희망 조건 입력
    webApp->>backend: 양식과 버전, 수정 시각, 미리보기 확인값 전달
    backend->>postgres: 본인 계정과 프로필 및 현재 버전 조회
    postgres-->>backend: 현재 프로필과 구직 상태
    backend->>backend: 담당 대상과 급여 및 시간 검사와 연락처 포함 검사
    alt 저장 가능
        backend->>postgres: 프로필과 과목 및 지역과 시간표를 같은 트랜잭션으로 저장
        backend->>postgres: 중요 조건이 바뀌었으면 같은 트랜잭션에서 진행 중인 추천에 반영
        postgres-->>backend: 변경된 조건 버전과 저장 결과
        backend-->>webApp: 저장된 프로필과 현재 구직 상태 반환
        webApp-->>instructorUser: 저장 결과 표시
    else 값 오류 또는 연락처와 학원명 포함
        backend-->>webApp: 저장하지 않고 입력란별 오류 반환
        webApp-->>instructorUser: 해당 입력란에 오류 표시
    end
```

</details>
