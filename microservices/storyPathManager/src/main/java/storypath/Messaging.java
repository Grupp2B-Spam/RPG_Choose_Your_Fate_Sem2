package storypath;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.sql.SQLException;
import java.time.DateTimeException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;

@Configuration
class Messaging {
    @Bean Declarables topology(@Value("${story.queue}") String name) {
        var exchange = new TopicExchange("scenemanager.events", true, false);
        var dead = new Queue(name + ".dead", true);
        var queue = QueueBuilder.durable(name).deadLetterExchange("").deadLetterRoutingKey(dead.getName()).build();
        var binding = BindingBuilder.bind(queue).to(exchange).with("player-choice.made");
        return new Declarables(exchange, dead, queue, binding);
    }

    private final ObjectMapper json;
    private final History history;
    Messaging(ObjectMapper json, History history) { this.json = json; this.history = history; }

    @RabbitListener(queues="${story.queue}")
    void accept(Message message) throws IOException, SQLException {
        try {
            history.record(Choice.parse(json.readTree(message.getBody())));
        } catch (IllegalArgumentException | DateTimeException | JsonProcessingException invalid) {
            throw new AmqpRejectAndDontRequeueException("Invalid PlayerChoiceMade", invalid);
        }
    }
}
