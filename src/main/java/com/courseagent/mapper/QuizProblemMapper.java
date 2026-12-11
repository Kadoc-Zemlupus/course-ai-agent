package com.courseagent.mapper;

import com.courseagent.domain.QuizProblem;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface QuizProblemMapper {

    @Insert("INSERT INTO quiz_problem(problem_id, session_id, course_code, question_type, topic, question_text, " +
            "reference_answer, rubric_json, reference_citation, answer_times, last_correct, last_score, created_at, updated_at) " +
            "VALUES(#{problemId}, #{sessionId}, #{courseCode}, #{questionType}, #{topic}, #{questionText}, " +
            "#{referenceAnswer}, #{rubricJson}, #{referenceCitation}, #{answerTimes}, #{lastCorrect}, #{lastScore}, #{createdAt}, #{updatedAt})")
    int insert(QuizProblem problem);

    @Select("SELECT * FROM quiz_problem WHERE problem_id = #{problemId}")
    QuizProblem findById(@Param("problemId") String problemId);

    @Update("UPDATE quiz_problem SET answer_times = answer_times + 1, last_correct = #{lastCorrect}, " +
            "last_score = #{lastScore}, updated_at = #{updatedAt} WHERE problem_id = #{problemId}")
    int recordAttempt(@Param("problemId") String problemId,
                      @Param("lastCorrect") boolean lastCorrect,
                      @Param("lastScore") int lastScore,
                      @Param("updatedAt") LocalDateTime updatedAt);

    @Select("SELECT * FROM quiz_problem WHERE session_id = #{sessionId} " +
            "AND (#{courseCode} IS NULL OR #{courseCode} = '' OR #{courseCode} = 'ALL' OR course_code = #{courseCode}) " +
            "AND last_correct = 0 ORDER BY updated_at DESC")
    List<QuizProblem> findWrongBook(@Param("sessionId") String sessionId, @Param("courseCode") String courseCode);
}
