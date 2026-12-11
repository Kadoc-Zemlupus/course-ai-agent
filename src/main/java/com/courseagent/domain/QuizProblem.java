package com.courseagent.domain;

import java.time.LocalDateTime;

public class QuizProblem {
    private String problemId;
    private String sessionId;
    private String courseCode;
    private String questionType; // MCQ or SHORT_ANSWER
    private String topic;
    private String questionText;
    private String referenceAnswer;
    private String rubricJson;
    private String referenceCitation;
    private Integer answerTimes;
    private Boolean lastCorrect;
    private Integer lastScore;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public String getProblemId() { return problemId; }
    public void setProblemId(String problemId) { this.problemId = problemId; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public String getCourseCode() { return courseCode; }
    public void setCourseCode(String courseCode) { this.courseCode = courseCode; }
    public String getQuestionType() { return questionType; }
    public void setQuestionType(String questionType) { this.questionType = questionType; }
    public String getTopic() { return topic; }
    public void setTopic(String topic) { this.topic = topic; }
    public String getQuestionText() { return questionText; }
    public void setQuestionText(String questionText) { this.questionText = questionText; }
    public String getReferenceAnswer() { return referenceAnswer; }
    public void setReferenceAnswer(String referenceAnswer) { this.referenceAnswer = referenceAnswer; }
    public String getRubricJson() { return rubricJson; }
    public void setRubricJson(String rubricJson) { this.rubricJson = rubricJson; }
    public String getReferenceCitation() { return referenceCitation; }
    public void setReferenceCitation(String referenceCitation) { this.referenceCitation = referenceCitation; }
    public Integer getAnswerTimes() { return answerTimes; }
    public void setAnswerTimes(Integer answerTimes) { this.answerTimes = answerTimes; }
    public Boolean getLastCorrect() { return lastCorrect; }
    public void setLastCorrect(Boolean lastCorrect) { this.lastCorrect = lastCorrect; }
    public Integer getLastScore() { return lastScore; }
    public void setLastScore(Integer lastScore) { this.lastScore = lastScore; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
