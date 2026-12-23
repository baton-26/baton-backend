package baton.batonback.academy.domain;

/** 학원 검수 묶음의 시작 사유다. 보완 제출이나 운영자의 결정으로 바뀌지 않는다. */
public enum VerificationType {
    INITIAL,
    REVERIFICATION,
    REAPPLICATION
}
