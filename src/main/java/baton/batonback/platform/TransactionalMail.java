package baton.batonback.platform;

/** 업무 모듈이 메일 전달 방식과 무관하게 한 수신자에게 일반 텍스트를 보낸다. */
public interface TransactionalMail {

    /** 원문은 전달 중에만 보관하고 주소와 내용을 기록하지 않는다. */
    void deliver(String recipient, String subject, String body);
}
