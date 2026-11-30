package dk.ek.gruppe2.chooseyourfate.config;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String QUEST_UPDATED_QUEUE = "quest.updated";

    @Bean
    public Queue questUpdatedQueue() {
        return new Queue(QUEST_UPDATED_QUEUE, true);
    }
    @Bean
    public MessageConverter jsonMessageConverter() {
        return new JacksonJsonMessageConverter();
    }
}
