package dk.ek.gruppe2.chooseyourfate.handlers;

import dk.ek.gruppe2.chooseyourfate.dto.ItemDefinitionPayload;
import dk.ek.gruppe2.chooseyourfate.dto.RaceDefinitionPayload;
import dk.ek.gruppe2.chooseyourfate.service.ItemService;
import dk.ek.gruppe2.chooseyourfate.service.QuestService;
import dk.ek.gruppe2.chooseyourfate.service.RaceDetailsService;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class RabbitConsumer {

    private final ItemService itemService;
    private final RaceDetailsService raceDetailsService;
    private final QuestService questService;

    public RabbitConsumer(ItemService itemService, QuestService questService, RaceDetailsService raceDetailsService) {
        this.itemService = itemService;
        this.questService = questService;
        this.raceDetailsService = raceDetailsService;
    }

    @RabbitListener(queues = "charactermanager.race-definitions")
    public void consumeRaceDefinition(
            RabbitEvent<RaceDefinitionPayload> event) {

        raceDetailsService.updateRaceDefinition(event.getPayload());
    }

    @RabbitListener(queues = "charactermanager.item-rules")
    public void consumeItemDefinition(
            RabbitEvent<ItemDefinitionPayload> event) {

        itemService.updateItemDefinition(event.getPayload());
    }

}
