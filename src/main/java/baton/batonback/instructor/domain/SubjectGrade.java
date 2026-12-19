package baton.batonback.instructor.domain;

/** 과목마다 허용하는 수강 대상이 다르므로 조합 자체를 하나의 값으로 관리한다. */
public record SubjectGrade(String subjectCode, String gradeCode) {}
