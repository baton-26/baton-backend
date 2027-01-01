# 공개된 연락처와 면접 장소 열람하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/DFQ3AJp5va8Kkfv8E)

연락처 화면을 열 때마다 현재 열람 자격을 확인합니다. 과거에 한 번 동의했다는 사실만으로 계속 보여주지 않습니다.

**API** · [상대 정보 열람](../../interview-api.md#상대-정보-열람)은 본인 미리보기와 나뉩니다. 일반 운영자는 `403`, 자격이 없는 상대방이나 제3자는 `404`를 받습니다. 허용 감사가 저장되어야 값을 돌려주며 거부는 원래 요청의 롤백 뒤 별도 트랜잭션에서 기록합니다.

채용 확정 후에도 유효한 동의가 있다면 학원 제외 등록 시 양쪽 모두 종료합니다. 제외 해제는 동의나 채용 관계를 바꾸지 않습니다.

## 면접과 채용 결과에서 열람 상태 확인

면접 진행을 기록한 뒤에는 채용 결과의 매칭 ID로 [공개 상태](../../interview-api.md#공개-상태-조회)를 조회합니다. 종료된 면접의 동의 화면을 다시 열지 않습니다.

```mermaid
sequenceDiagram
    actor member as 원장 또는 강사
    participant screen as 면접·채용 결과 화면
    participant api as 바톤 서버
    screen->>api: 공개 상태 조회
    api-->>screen: 열람 가능 여부와 기한, 비교 값
    opt 열람 가능
        member->>screen: 연락처 확인
        screen->>api: 원문 요청
        api->>api: 자격 재검사와 열람 감사
        api-->>screen: 허용된 원문과 같은 시점의 비교 값
        loop 원문을 표시하는 동안
            screen->>api: 공개 상태만 재확인
            api-->>screen: 현재 자격과 비교 값
            break 기한 도달, 권한 상실, 조회 실패 또는 변경 감지
                screen->>screen: 원문 삭제와 이전 요청 무효화
            end
        end
    end
```

장소만 변경되면 강사의 `venueRevision`과 `disclosureVersion`이 바뀝니다. 강사 화면은 기존 정보를 지우고 장소 변경을 안내합니다. 다시 누를 때만 원문을 조회합니다. 원장이 보는 강사 정보의 버전과 양측 동의는 유지됩니다.

## 실제 원문 열람과 감사

<!-- rendered-sequence -->
![공개된 연락처와 면접 장소 열람하기](./images/06-private-info-read.svg)

[그림 크게 보기](./images/06-private-info-read.svg)

1. 로그인한 회원이 해당 매칭에 고정된 원장 또는 강사인지 확인합니다. 다른 학원 회원이나 일반 운영자라는 이유만으로 당사자 열람 API를 통과시키지 않습니다.
2. 양측의 면접 희망, 동의한 일정과 현재 선택·확정한 일정의 일치, 종료되지 않은 양측 동의와 최신 정보 버전을 확인합니다. 회원·학원 검수·양방향 차단·제재·제외 상태도 확인합니다. 채용 이의 확인 중에는 공개하지 않습니다.
3. 면접 취소·차단·일정 변경과 경합하는 관련 행을 같은 순서로 잠그고, 허용한 항목만 가져와 열람 감사를 기록합니다. 연락처 원문을 감사 로그·일반 로그·익명 조건 사본에 복제하지 않습니다.
4. 통과하면 필요한 정보만 반환하고, 실패하면 값 없이 숨김 상태를 반환합니다. 브라우저가 이전 API 응답을 저장해 다시 노출하지 않도록 캐시 정책과 화면 초기화를 함께 구현합니다.
5. 강사에게는 학원명·담당자 연락처·면접 장소(별도 장소가 없으면 학원 주소)를, 원장에게는 강사 이름·연락처를 반환합니다. 동의와 자격이 유효하면 일반 결과 대기 중과 채용 확정 후 7일 미만까지 열람할 수 있습니다. 무응답 확정은 원래 확인 기한을 기준으로 합니다. 미채용·취소·미진행 종료 또는 [채용 이의 접수](09b-hiring-confirm.md) 시에는 즉시 숨깁니다. 이후 채용으로 확정돼도 종료한 동의는 복원하지 않습니다.

**관련 테이블:** `match_case`, `interview`, `interview_slot`, `disclosure_consent`, `account`, `academy`, `account_block`, `account_sanction`, `instructor_excluded_academy`, `audit_event`.

**구현 유의:** 일반 개인정보는 현재 PostgreSQL에 원문으로 저장하지만 외부 API의 열람 권한은 별도로 제한합니다. 프런트엔드에서 가리는 것만으로 보호하지 않습니다. 동의가 종료된 뒤 시작하는 조회는 실패해야 하며, 이미 전달받아 복사·저장한 정보까지 회수할 수는 없습니다. 운영자의 업무상 열람은 목적·권한·감사 기준을 둔 별도 흐름이 필요합니다.

다음: [면접 진행 여부 기록](08-interview-held-record.md) · 첫 버전 범위 밖: [공개 동의 철회](07-disclosure-withdraw.md)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor party as 매칭 당사자
    participant service as 정보 공개 서비스
    participant database as PostgreSQL
    party->>service: 이 매칭의 연락처와 장소 조회
    service->>database: 당사자와 일정 및 동의와 보호 상태 잠금 조회
    database-->>service: 현재 상태와 정보 버전
    service->>service: 현재 일정·양측 동의·채용 이의 및 채용 확정 후 7일 기한과 열람 자격 검사
    alt 공개 조건을 모두 충족
        service->>database: 허용 원문 조회와 열람 감사 기록 후 커밋
        database-->>service: 동의한 항목의 값
        service-->>party: 허용된 이름과 연락처 및 장소
    else 공개 조건을 충족하지 못함
        service->>database: 열람 거절 감사 기록 후 커밋
        service-->>party: 숨김 상태와 필요한 다음 행동
    end
```

</details>
