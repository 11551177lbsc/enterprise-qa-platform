package com.haust.ailll.mapper;

import com.haust.ailll.entity.SupportTicket;
import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface SupportTicketMapper {

    String TICKET_FROM = """
            FROM support_ticket t
            LEFT JOIN support_ticket_detail d ON d.ticket_id = t.id
            """;
    String TICKET_SELECT = """
            SELECT t.*, d.category, d.product_model, d.sla_due_at, d.knowledge_confidence,
                   d.escalation_reason, d.resolution_code, d.assigned_to,
                   CASE
                       WHEN t.status NOT IN ('OPEN', 'IN_PROGRESS') OR d.sla_due_at IS NULL THEN NULL
                       WHEN NOW() >= d.sla_due_at THEN 'OVERDUE'
                       WHEN DATE_ADD(NOW(), INTERVAL 4 HOUR) >= d.sla_due_at THEN 'DUE_SOON'
                       ELSE 'ON_TIME'
                   END AS sla_state
            """ + TICKET_FROM;
    String LIST_FILTER = """
            <where>
                t.deleted_at IS NULL
                <if test="owner != null">AND t.user_id = #{owner}</if>
                <if test="assignee != null">AND d.assigned_to = #{assignee}</if>
                <if test="unassigned">AND d.assigned_to IS NULL AND t.status IN ('OPEN', 'IN_PROGRESS')</if>
                <if test="status != null">AND t.status = #{status}</if>
                <if test="sla != null">
                    AND t.status IN ('OPEN', 'IN_PROGRESS')
                    <choose>
                        <when test="sla == 'OVERDUE'">AND #{asOf} >= d.sla_due_at</when>
                        <otherwise>AND d.sla_due_at > #{asOf} AND DATE_ADD(#{asOf}, INTERVAL 4 HOUR) >= d.sla_due_at</otherwise>
                    </choose>
                </if>
            </where>
            """;

    @Select("<script>" + TICKET_SELECT + LIST_FILTER
            + " ORDER BY t.updated_at DESC, t.id DESC LIMIT #{size} OFFSET #{offset}</script>")
    List<SupportTicket> page(@Param("owner") Long owner, @Param("assignee") Long assignee,
                             @Param("unassigned") boolean unassigned, @Param("status") String status,
                             @Param("sla") String sla, @Param("asOf") LocalDateTime asOf,
                             @Param("offset") long offset, @Param("size") int size);

    @Select("<script>SELECT COUNT(*) " + TICKET_FROM + LIST_FILTER + "</script>")
    long count(@Param("owner") Long owner, @Param("assignee") Long assignee,
               @Param("unassigned") boolean unassigned, @Param("status") String status,
               @Param("sla") String sla, @Param("asOf") LocalDateTime asOf);

    @Select(TICKET_SELECT + "WHERE t.id = #{id} AND t.deleted_at IS NULL")
    SupportTicket findById(Long id);

    @Select(TICKET_SELECT + "WHERE t.id = #{id} AND t.deleted_at IS NULL FOR SHARE")
    SupportTicket readCurrent(long id);

    @Select(TICKET_SELECT + """
            WHERE t.user_id = #{userId} AND t.deleted_at IS NULL
            ORDER BY t.updated_at DESC, t.id DESC
            LIMIT 100
            """)
    List<SupportTicket> findByUserId(Long userId);

    @Select(TICKET_SELECT + "WHERE t.id = #{id} AND t.user_id = #{userId} AND t.deleted_at IS NULL")
    SupportTicket findOwned(@Param("id") Long id, @Param("userId") Long userId);

    @Insert("""
            INSERT INTO support_ticket(user_id, title, description, priority, status)
            VALUES(#{userId}, #{title}, #{description}, #{priority}, #{status})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SupportTicket ticket);

    @Update("""
            UPDATE support_ticket
            SET title = #{title}, description = #{description}, priority = #{priority},
                status = #{status}, version = version + 1, updated_at = NOW()
            WHERE id = #{id} AND user_id = #{userId} AND version = #{version} AND deleted_at IS NULL
            """)
    int updateOwned(SupportTicket ticket);

    @Update("""
            UPDATE support_ticket SET status = #{next}, version = version + 1, updated_at = NOW()
            WHERE id = #{id} AND version = #{version} AND status = #{previous} AND deleted_at IS NULL
            """)
    int advance(@Param("id") long id, @Param("version") int version,
                @Param("previous") String previous, @Param("next") String next);

    @Update("UPDATE support_ticket_detail SET assigned_to = #{agent} WHERE ticket_id = #{id} AND assigned_to IS NULL")
    int assign(@Param("id") long id, @Param("agent") long agent);

    @Update("UPDATE support_ticket_detail SET assigned_to = #{next} WHERE ticket_id = #{id} AND assigned_to = #{previous}")
    int reassign(@Param("id") long id, @Param("previous") long previous, @Param("next") long next);

    @Update("""
            UPDATE support_ticket SET deleted_at = NOW(), deleted_by = #{actor}, version = version + 1
            WHERE id = #{id} AND status = 'CLOSED' AND version = #{version} AND deleted_at IS NULL
            """)
    int markDeleted(@Param("id") long id, @Param("actor") long actor, @Param("version") int version);
}
