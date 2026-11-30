package dk.ek.gruppe2.chooseyourfate.handlers;

import dk.ek.gruppe2.chooseyourfate.config.RabbitConfig;
import dk.ek.gruppe2.chooseyourfate.dto.QuestResponseDTO;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

@Component
public class RabbitPublisher {

    private final RabbitTemplate rabbitTemplate;
    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(RabbitPublisher.class);

    public RabbitPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    public void publishQuestUpdated(QuestResponseDTO quest) {
        log.info("Publishing quest update");
        rabbitTemplate.convertAndSend(RabbitConfig.QUEST_UPDATED_QUEUE, quest);
        log.info("convertAndSend returned");
    }

}
