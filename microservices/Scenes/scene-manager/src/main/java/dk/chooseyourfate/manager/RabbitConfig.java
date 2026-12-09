package dk.chooseyourfate.manager;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {
    @Bean
    TopicExchange sceneManagerEvents() {
        return new TopicExchange("scenemanager.events", true, false);
    }

}
