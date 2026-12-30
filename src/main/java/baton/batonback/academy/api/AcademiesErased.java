package baton.batonback.academy.api;

import java.util.List;
import java.util.UUID;

/** 학원 원본을 지운 뒤 공고 모듈에 정리할 학원 번호만 보낸다. */
public record AcademiesErased(List<UUID> academies) {}
