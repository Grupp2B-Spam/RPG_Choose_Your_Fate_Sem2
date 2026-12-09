package dk.ek.gruppe2.chooseyourfate.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    @Bean
    public TopicExchange sceneManagerExchange() {
        return new TopicExchange("scenemanager.events", true, false);
    }

    @Bean
    public Queue playerChoiceQueue() {
        return QueueBuilder.durable("charactermanager.player-choice").build();
    }

    @Bean
    public Binding playerChoiceBinding() {
        return BindingBuilder.bind(playerChoiceQueue()).to(sceneManagerExchange()).with("player-choice.made");
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new JacksonJsonMessageConverter();
    }

    @Bean
    public TopicExchange storyContentExchange() {
        return new TopicExchange("storycontent.events", true, false);
    }

    @Bean
    public DirectExchange deadLetterExchange() {
        return new DirectExchange("dlx", true, false);
    }

    @Bean
    public Queue itemRulesQueue() {
        return QueueBuilder.durable("charactermanager.item-rules")
                .deadLetterExchange("dlx")
                .deadLetterRoutingKey("charactermanager.item-rules.dlq")
                .build();
    }

    @Bean
    public Binding itemRulesBinding() {
        return BindingBuilder.bind(itemRulesQueue())
                .to(storyContentExchange())
                .with("item-definition.updated");
    }

    @Bean
    public Queue itemRulesDeadLetterQueue() {
        return QueueBuilder.durable("charactermanager.item-rules.dlq")
                .build();
    }

    @Bean
    public Binding itemRulesDeadLetterBinding() {
        return BindingBuilder.bind(itemRulesDeadLetterQueue())
                .to(deadLetterExchange())
                .with("charactermanager.item-rules.dlq");
    }

    @Bean
    public Queue raceDefinitionsQueue() {
        return QueueBuilder.durable("charactermanager.race-definitions")
                .deadLetterExchange("dlx")
                .deadLetterRoutingKey("charactermanager.race-definitions.dlq")
                .build();
    }

    @Bean
    public Binding raceDefinitionsBinding() {
        return BindingBuilder.bind(raceDefinitionsQueue())
                .to(storyContentExchange())
                .with("race-definition.updated");
    }

    @Bean
    public Queue raceDefinitionsDeadLetterQueue() {
        return QueueBuilder.durable("charactermanager.race-definitions.dlq")
                .build();
    }

    @Bean
    public Binding raceDefinitionsDeadLetterBinding() {
        return BindingBuilder.bind(raceDefinitionsDeadLetterQueue())
                .to(deadLetterExchange())
                .with("charactermanager.race-definitions.dlq");
    }
}
