package baton.batonback.shared;

/**
 * 오류 응답의 {@code code}와 HTTP 상태, 기본 설명을 한 묶음으로 정의한다.
 *
 * <p>모듈마다 자기 영역의 오류 코드를 enum으로 만들어 이 인터페이스를 구현한다.
 * 모든 모듈이 함께 쓰는 코드는 {@link CommonErrorCode}에 있다.
 * {@code domain} 패키지에서도 쓸 수 있도록 Spring 타입을 쓰지 않는다.
 */
public interface ErrorCode {

    /**
     * 화면이 분기에 쓰는 오류 코드를 반환한다.
     *
     * <p>{@code 영역_이유} 형태의 영어 대문자다. 한번 정한 코드의 뜻은 바꾸지 않는다.
     *
     * @return 응답의 {@code code}에 넣는 값
     */
    String code();

    /**
     * 이 오류에 답할 HTTP 상태 코드를 반환한다.
     *
     * @return 400, 404, 409 같은 HTTP 상태 코드
     */
    int status();

    /**
     * 사용자에게 보여 줄 기본 설명을 반환한다.
     *
     * <p>응답에 그대로 나가므로 개인정보, SQL, 내부 클래스 이름을 넣지 않는다.
     *
     * @return 응답의 {@code detail}에 넣는 문장
     */
    String message();
}
