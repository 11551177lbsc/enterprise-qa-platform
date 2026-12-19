package com.haust.ailll.mapper;

import org.apache.ibatis.annotations.*;

@Mapper
public interface AgentToolExecutionMapper {

    record Execution(long userId, String toolName, String requestDigest, String status,
                     String responseJson, Integer errorHttpStatus, String errorMessage) {}

    @Insert("""
            INSERT IGNORE INTO agent_tool_execution(invocation_id, user_id, tool_name, request_digest, status)
            VALUES(#{invocationId}, #{userId}, #{toolName}, #{digest}, 'PROCESSING')
            """)
    int reserve(@Param("invocationId") String invocationId,
                @Param("userId") Long userId,
                @Param("toolName") String toolName,
                @Param("digest") String digest);

    @Select("""
            SELECT user_id, tool_name, request_digest, status, response_json, error_http_status, error_message
            FROM agent_tool_execution WHERE invocation_id = #{invocationId} FOR UPDATE
            """)
    Execution lockById(String invocationId);

    @Update("""
            UPDATE agent_tool_execution
            SET status = 'SUCCEEDED', response_json = #{responseJson}, error_message = NULL, updated_at = NOW()
            WHERE invocation_id = #{invocationId} AND status = 'PROCESSING'
            """)
    int complete(@Param("invocationId") String invocationId, @Param("responseJson") String responseJson);

    @Update("""
            UPDATE agent_tool_execution
            SET status = 'FAILED', error_http_status = #{httpStatus}, error_message = #{message}, updated_at = NOW()
            WHERE invocation_id = #{invocationId} AND status = 'PROCESSING'
            """)
    int fail(@Param("invocationId") String invocationId, @Param("httpStatus") int httpStatus,
             @Param("message") String message);
}
