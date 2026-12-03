package dk.ek.gruppe2.recapmanager.config;

import dk.ek.gruppe2.recapmanager.grpc.speech.v1.*;
import dk.ek.gruppe2.recapmanager.speech.*;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SpeechProperties.class)
public class SpeechClientConfig {
    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel speechChannel(SpeechProperties properties) {
        var builder = ManagedChannelBuilder.forTarget(properties.getTarget());
        if (properties.isPlaintext()) builder.usePlaintext();
        else builder.useTransportSecurity();
        return builder.build();
    }

    @Bean
    public SpeechClient grpcSpeechClient(@Qualifier("speechChannel") ManagedChannel channel,
                                         SpeechProperties properties) {
        return new GrpcSpeechClient(SpeechServiceGrpc.newBlockingStub(channel), properties);
    }

}
