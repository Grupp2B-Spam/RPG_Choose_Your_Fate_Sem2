package dk.ek.gruppe2.recapmanager.config;

import dk.ek.gruppe2.recapmanager.grpc.storypath.v1.StoryPathServiceGrpc;
import dk.ek.gruppe2.recapmanager.storypath.*;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.beans.factory.annotation.Qualifier;

@Configuration
@EnableConfigurationProperties(StoryPathProperties.class)
public class StoryPathClientConfig {
    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel storyPathChannel(StoryPathProperties properties) {
        var builder = ManagedChannelBuilder.forTarget(properties.getTarget());
        if (properties.isPlaintext()) builder.usePlaintext();
        else builder.useTransportSecurity();
        return builder.build();
    }

    @Bean
    public JourneyHistoryClient grpcJourneyHistoryClient(@Qualifier("storyPathChannel") ManagedChannel storyPathChannel, StoryPathProperties properties) {
        return new GrpcJourneyHistoryClient(StoryPathServiceGrpc.newBlockingStub(storyPathChannel), properties);
    }

}
