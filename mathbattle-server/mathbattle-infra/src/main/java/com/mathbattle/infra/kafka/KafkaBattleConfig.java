package com.mathbattle.infra.kafka;

import com.mathbattle.infra.config.MathBattleProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaBattleConfig {

    @Bean
    public NewTopic battleConfirmedTopic(MathBattleProperties props) {
        String topic = (props.kafka() != null && props.kafka().battleConfirmedTopic() != null)
                ? props.kafka().battleConfirmedTopic()
                : "mathbattle.battle.confirmed";
        return TopicBuilder.name(topic)
                .partitions(3)
                .replicas(1)
                .build();
    }
}
