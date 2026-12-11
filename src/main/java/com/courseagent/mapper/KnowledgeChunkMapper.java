package com.courseagent.mapper;

import com.courseagent.domain.KnowledgeChunk;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface KnowledgeChunkMapper {

    @Insert("INSERT INTO knowledge_chunk(doc_id, course_code, file_name, page_no, chunk_index, content, embedding_json) " +
            "VALUES(#{docId}, #{courseCode}, #{fileName}, #{pageNo}, #{chunkIndex}, #{content}, #{embeddingJson})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeChunk chunk);

    @Insert({
            "<script>",
            "INSERT INTO knowledge_chunk(doc_id, course_code, file_name, page_no, chunk_index, content, embedding_json) VALUES ",
            "<foreach collection='chunks' item='c' separator=','>",
            "(#{c.docId}, #{c.courseCode}, #{c.fileName}, #{c.pageNo}, #{c.chunkIndex}, #{c.content}, #{c.embeddingJson})",
            "</foreach>",
            "</script>"
    })
    int insertBatch(@Param("chunks") List<KnowledgeChunk> chunks);

    @Delete("DELETE FROM knowledge_chunk WHERE doc_id = #{docId}")
    int deleteByDocId(@Param("docId") Long docId);

    @Select("SELECT * FROM knowledge_chunk ORDER BY id")
    List<KnowledgeChunk> findAll();

    @Select("SELECT * FROM knowledge_chunk WHERE course_code = #{courseCode} ORDER BY id")
    List<KnowledgeChunk> findByCourseCode(@Param("courseCode") String courseCode);

    @Select("SELECT COUNT(*) FROM knowledge_chunk")
    long countAll();

    @Select("SELECT COUNT(*) FROM knowledge_chunk WHERE course_code = #{courseCode}")
    long countByCourseCode(@Param("courseCode") String courseCode);
}
