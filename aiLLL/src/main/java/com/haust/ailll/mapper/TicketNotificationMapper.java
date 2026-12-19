package com.haust.ailll.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface TicketNotificationMapper {
    record Notification(long id, long ticketId, String title, String eventType,
                        LocalDateTime createdAt, LocalDateTime readAt) {}

    String FROM = """
            FROM support_ticket_notification n
            JOIN support_ticket_event e ON e.id = n.event_id
            JOIN support_ticket t ON t.id = e.ticket_id
            """;
    String VISIBLE = """
            WHERE n.recipient_user_id = #{actor} AND t.deleted_at IS NULL
              AND (#{staff} OR t.user_id = #{actor})
            """;
    String READ_FILTER = " AND (NOT #{unread} OR n.read_at IS NULL)";

    @Insert("""
            INSERT INTO support_ticket_notification (event_id, recipient_user_id)
            VALUES (#{eventId}, #{recipient})
            ON DUPLICATE KEY UPDATE id = id
            """)
    void publish(@Param("eventId") long eventId, @Param("recipient") long recipient);

    @Select("""
            SELECT n.id, t.id AS ticket_id, t.title, e.event_type, e.created_at, n.read_at
            """ + FROM + VISIBLE + READ_FILTER + " ORDER BY n.id DESC LIMIT #{limit} OFFSET #{offset}")
    List<Notification> page(@Param("actor") long actor, @Param("staff") boolean staff, @Param("unread") boolean unread,
                            @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT COUNT(*) " + FROM + VISIBLE + READ_FILTER)
    long count(@Param("actor") long actor, @Param("staff") boolean staff, @Param("unread") boolean unread);

    @Update("UPDATE support_ticket_notification n"
            + " JOIN support_ticket_event e ON e.id = n.event_id"
            + " JOIN support_ticket t ON t.id = e.ticket_id"
            + " SET n.read_at = COALESCE(n.read_at, NOW()) " + VISIBLE + " AND n.id = #{id}")
    int markRead(@Param("actor") long actor, @Param("staff") boolean staff, @Param("id") long id);

    @Select("SELECT n.id " + FROM + VISIBLE + " AND n.id = #{id}")
    Long findVisible(@Param("actor") long actor, @Param("staff") boolean staff, @Param("id") long id);
}
