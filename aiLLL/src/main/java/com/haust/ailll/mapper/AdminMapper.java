package com.haust.ailll.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AdminMapper {
    record Account(long id, String username, String email, String role,
                   LocalDateTime createdAt, LocalDateTime disabledAt) {}
    record Overview(long activeAccounts, long disabledAccounts, long openTickets,
                    long inProgressTickets, long resolvedTickets, long closedTickets) {}
    record Assignee(long id, String username) {}

    String ACCOUNTS = """
            FROM `user` u LEFT JOIN user_role r ON r.user_id = u.id
            """;
    String ACCOUNT_FIELDS = """
            SELECT u.id, u.username, u.email, COALESCE(r.role, 'USER') AS role,
                   u.create_time AS createdAt, u.disabled_at AS disabledAt
            """;
    String ACCOUNT_FILTER = """
            <where>
              <if test="query != null">
                (LOCATE(#{query}, u.username) &gt; 0 OR LOCATE(#{query}, u.email) &gt; 0)
              </if>
              <if test="active != null">
                <choose>
                  <when test="active">AND u.disabled_at IS NULL</when>
                  <otherwise>AND u.disabled_at IS NOT NULL</otherwise>
                </choose>
              </if>
            </where>
            """;

    @Select("<script>" + ACCOUNT_FIELDS + ACCOUNTS + ACCOUNT_FILTER
            + " ORDER BY u.id DESC LIMIT #{size} OFFSET #{offset}</script>")
    List<Account> accounts(@Param("query") String query, @Param("active") Boolean active,
                           @Param("size") int size, @Param("offset") long offset);

    @Select("<script>SELECT COUNT(*) " + ACCOUNTS + ACCOUNT_FILTER + "</script>")
    long countAccounts(@Param("query") String query, @Param("active") Boolean active);

    @Select(ACCOUNT_FIELDS + ACCOUNTS + " WHERE u.id = #{id} FOR UPDATE")
    Account lockAccount(long id);

    @Select("""
            SELECT u.id, u.username FROM `user` u JOIN user_role r ON r.user_id = u.id
            WHERE u.disabled_at IS NULL AND r.role = 'SUPPORT_AGENT'
              AND (#{query} IS NULL OR LOCATE(#{query}, u.username) > 0)
            ORDER BY u.username, u.id LIMIT 30
            """)
    List<Assignee> assignees(@Param("query") String query);

    @Select("""
            SELECT (SELECT COUNT(*) FROM `user` WHERE disabled_at IS NULL) AS activeAccounts,
                   (SELECT COUNT(*) FROM `user` WHERE disabled_at IS NOT NULL) AS disabledAccounts,
                   COUNT(CASE WHEN status = 'OPEN' THEN 1 END) AS openTickets,
                   COUNT(CASE WHEN status = 'IN_PROGRESS' THEN 1 END) AS inProgressTickets,
                   COUNT(CASE WHEN status = 'RESOLVED' THEN 1 END) AS resolvedTickets,
                   COUNT(CASE WHEN status = 'CLOSED' THEN 1 END) AS closedTickets
            FROM support_ticket WHERE deleted_at IS NULL
            """)
    Overview overview();

    @Insert("""
            INSERT INTO user_role(user_id, role) VALUES(#{id}, #{role})
            ON DUPLICATE KEY UPDATE role = #{role}
            """)
    void setRole(@Param("id") long id, @Param("role") String role);

    @Update("""
            UPDATE `user` SET disabled_at = CASE WHEN #{active} THEN NULL ELSE NOW() END
            WHERE id = #{id}
            """)
    void setActive(@Param("id") long id, @Param("active") boolean active);

    @Select("""
            SELECT t.id FROM support_ticket_detail d JOIN support_ticket t ON t.id = d.ticket_id
            WHERE d.assigned_to = #{id} AND t.deleted_at IS NULL AND t.status <> 'CLOSED'
            LIMIT 1 FOR UPDATE
            """)
    Long findAssignedUnclosedTicket(long id);
}
