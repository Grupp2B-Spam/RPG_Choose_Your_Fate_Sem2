package dk.ek.gruppe2.chooseyourfate.handlers;

import dk.ek.gruppe2.chooseyourfate.dto.ItemDefinitionPayload;
import dk.ek.gruppe2.chooseyourfate.dto.RabbitEvent;
import dk.ek.gruppe2.chooseyourfate.dto.RaceDefinitionPayload;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class RabbitConsumer {

    @RabbitListener(queues = "charactermanager.item-rules")
    public void consumeItemDefinition(
            RabbitEvent<ItemDefinitionPayload> event) {

        // Handle item definition
    }

    @RabbitListener(queues = "charactermanager.race-definitions")
    public void consumeRaceDefinition(
            RabbitEvent<RaceDefinitionPayload> event) {

        // Handle race definition
    }
}
