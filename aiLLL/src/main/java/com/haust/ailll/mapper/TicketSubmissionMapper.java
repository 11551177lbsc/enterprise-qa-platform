package com.haust.ailll.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface TicketSubmissionMapper {
    record Receipt(String requestDigest, long ticketId) {}

    @Select("""
            SELECT request_digest, ticket_id FROM support_ticket_submission
            WHERE actor_user_id = #{actor} AND request_id = #{key} FOR UPDATE
            """)
    Receipt find(@Param("actor") long actor, @Param("key") String key);

    @Insert("""
            INSERT INTO support_ticket_submission(actor_user_id, request_id, request_digest, ticket_id)
            VALUES (#{actor}, #{key}, #{digest}, #{ticketId})
            """)
    void insert(@Param("actor") long actor, @Param("key") String key,
                @Param("digest") String digest, @Param("ticketId") long ticketId);
}
