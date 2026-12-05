package com.haust.ailll.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface TicketQuestionMapper {
    record Link(String runId, long ticketId, String title, String status, LocalDateTime deletedAt) {}
    record Source(String runId, String question, String attemptedSteps, String referencesJson) {}

    String LINK_SELECT = """
            SELECT o.run_id, t.id AS ticketId, t.title, t.status, t.deleted_at
            FROM support_ticket_question_origin o JOIN support_ticket t ON t.id = o.ticket_id
            WHERE t.user_id = #{actor}
            """;

    @Select(LINK_SELECT + " AND o.run_id = #{runId}")
    Link findLink(@Param("actor") long actor, @Param("runId") String runId);

    @Select(LINK_SELECT + " AND t.deleted_at IS NULL ORDER BY t.updated_at DESC, t.id DESC LIMIT 30")
    List<Link> recentLinks(long actor);

    @Select("""
            SELECT run_id, question, attempted_steps, references_json
            FROM support_ticket_question_origin WHERE ticket_id = #{ticketId}
            """)
    Source findSource(long ticketId);

    @Insert("""
            INSERT INTO support_ticket_question_origin(run_id, ticket_id, question, attempted_steps, references_json)
            VALUES (#{runId}, #{ticketId}, #{question}, #{attemptedSteps}, #{referencesJson})
            """)
    void insert(@Param("runId") String runId, @Param("ticketId") long ticketId, @Param("question") String question,
                @Param("attemptedSteps") String attemptedSteps, @Param("referencesJson") String referencesJson);
}
