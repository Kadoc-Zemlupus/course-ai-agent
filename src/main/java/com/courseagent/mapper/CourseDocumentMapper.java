package com.courseagent.mapper;

import com.courseagent.domain.CourseDocument;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface CourseDocumentMapper {

    @Select("SELECT * FROM course_document WHERE course_code = #{courseCode} AND file_name = #{fileName}")
    CourseDocument findByCourseAndFile(@Param("courseCode") String courseCode, @Param("fileName") String fileName);

    @Select("SELECT * FROM course_document ORDER BY course_code, file_name")
    List<CourseDocument> findAll();

    @Select("SELECT * FROM course_document WHERE course_code = #{courseCode} ORDER BY file_name")
    List<CourseDocument> findByCourseCode(@Param("courseCode") String courseCode);

    @Insert("INSERT INTO course_document(course_code, file_name, file_hash, total_pages, chunk_count, created_at) " +
            "VALUES(#{courseCode}, #{fileName}, #{fileHash}, #{totalPages}, #{chunkCount}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(CourseDocument doc);

    @Delete("DELETE FROM course_document WHERE id = #{id}")
    int deleteById(@Param("id") Long id);
}
