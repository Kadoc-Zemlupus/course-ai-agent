package com.courseagent.controller;

import com.courseagent.domain.QuizProblem;
import com.courseagent.service.QuizService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/quiz")
public class QuizController {

    private final QuizService quizService;

    public QuizController(QuizService quizService) {
        this.quizService = quizService;
    }

    @GetMapping("/wrong-book")
    public List<QuizProblem> wrongBook(
            @RequestParam(defaultValue = "default-session") String sessionId,
            @RequestParam(defaultValue = "ALL") String courseCode) {
        return quizService.getWrongBook(sessionId, courseCode);
    }
}
