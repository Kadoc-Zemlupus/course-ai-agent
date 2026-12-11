package com.courseagent.mapper;

import com.courseagent.domain.ChatAuditLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;

@Mapper
public interface ChatAuditLogMapper {

    @Insert("INSERT INTO chat_audit_log(trace_id, session_id, course_code, route_type, cache_hit, latency_ms, " +
            "prompt_tokens, completion_tokens, status_code, created_at) " +
            "VALUES(#{traceId}, #{sessionId}, #{courseCode}, #{routeType}, #{cacheHit}, #{latencyMs}, " +
            "#{promptTokens}, #{completionTokens}, #{statusCode}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ChatAuditLog log);
}
