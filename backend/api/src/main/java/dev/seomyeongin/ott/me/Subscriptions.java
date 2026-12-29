package dev.seomyeongin.ott.me;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 사람마다 구독 중인 OTT. 비어 있으면 = 모든 OTT. */
@Component
public class Subscriptions {

    private final JdbcClient jdbc;

    public Subscriptions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Integer> list(long userId) {
        return jdbc.sql("select provider_id from user_subscription where user_id = ? order by provider_id")
                .param(userId).query(Integer.class).list();
    }

    @Transactional
    public List<Integer> replace(long userId, List<Integer> providerIds) {
        jdbc.sql("delete from user_subscription where user_id = ?").param(userId).update();
        if (providerIds != null && !providerIds.isEmpty()) {
            jdbc.sql("""
                    insert into user_subscription (user_id, provider_id)
                    select :user, id from provider where id in (:ids) and enabled on conflict do nothing
                    """).param("user", userId).param("ids", providerIds).update();
        }
        return list(userId);
    }

    /**
     * SQL 조건: 작품 별칭(alias)을 구독 OTT 중 하나에서 볼 수 있는가 (따로 돈을 내는 대여 · 구매는 빼고). 구독이 비어 있으면 "true".
     * 파라미터를 쓰지 않도록 id 목록을 정수로 직접 넣는다 (DB에서 읽은 정수라 안전).
     */
    public String sqlFilter(String alias, long userId) {
        List<Integer> ids = list(userId);
        if (ids.isEmpty()) {
            return "true";
        }
        return "exists (select 1 from title_ott tp where tp.title_id = " + alias + ".id and tp.provider_id in ("
                + String.join(",", ids.stream().map(String::valueOf).toList()) + "))";
    }
}
