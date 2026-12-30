# 지역 선택 API

[API 목차](convention/api-convention.md) · [학원](academy-api.md) · [강사 프로필](instructor-api.md) · [구인 공고](job-api.md)

로그인한 회원이 소재지, 희망 지역, 근무 지역을 선택할 때 `GET /api/v1/regions`를 호출한다. [익명 게시판](job-board-api.md)의 지역 필터는 조회자의 역할에 따라 범위가 다르다.

| 선택 순서 | 요청 | `items`의 `level` |
| --- | --- | --- |
| 시·도 | `GET /api/v1/regions` | `SIDO` |
| 시·군·구 | `GET /api/v1/regions?parentId=4700000000` | `SIGUNGU` |
| 읍·면·동 | `GET /api/v1/regions?parentId=4719000000` | `EUPMYEONDONG` |

선택한 항목의 `id`를 다음 요청의 `parentId`로 보낸다. 최초 요청에서는 이 매개변수를 생략한다. 두 값은 모두 숫자 10자리의 문자열이다. 시·도의 응답에서는 `parentId`가 `null`이다.

## 경상북도 선택 시 응답 예시

```json
{
  "items": [
    {"id": "4719000000", "name": "구미시", "level": "SIGUNGU", "parentId": "4700000000"}
  ],
  "nextCursor": null
}
```

- `200`은 바로 아래 단계의 전체 목록이다. 이름순으로 정렬하며 같은 이름은 코드순이다. 페이지를 나누지 않아 `nextCursor`는 항상 `null`이다.
- 형식에 맞지만 등록되지 않은 코드나 읍·면·동을 보내면 `200`과 `{"items": [], "nextCursor": null}`을 받는다.
- 빈 문자열을 포함해 코드가 숫자 10자리가 아니면 `400 REQUEST_INVALID`다. 비로그인은 `401 AUTH_LOGIN_REQUIRED`다.
