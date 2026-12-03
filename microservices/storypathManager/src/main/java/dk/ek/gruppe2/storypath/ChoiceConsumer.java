package dk.ek.gruppe2.storypath;

import java.time.DateTimeException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
class ChoiceConsumer {
    static final String EXCHANGE = "scenemanager.events";
    static final String ROUTING_KEY = "player-choice.made";

    private final ObjectMapper json;
    private final ChoiceHistory history;

    ChoiceConsumer(ObjectMapper json, ChoiceHistory history) {
        this.json = json;
        this.history = history;
    }

    @Bean
    static Declarables storyPathTopology(@Value("${storypath.rabbit.queue}") String queueName) {
        var exchange = new TopicExchange(EXCHANGE);
        var dead = QueueBuilder.durable(queueName + ".dead").build();
        var queue = QueueBuilder.durable(queueName)
                .deadLetterExchange("")
                .deadLetterRoutingKey(dead.getName())
                .build();
        return new Declarables(exchange, dead, queue, BindingBuilder.bind(queue).to(exchange).with(ROUTING_KEY));
    }

    @RabbitListener(queues = "${storypath.rabbit.queue}")
    public void receive(Message message) {
        try {
            history.record(ChoiceEvent.parse(json.readTree(message.getBody())));
        } catch (JacksonException | DateTimeException | IllegalArgumentException invalid) {
            throw new AmqpRejectAndDontRequeueException("Invalid player choice event", invalid);
        }
    }
}
