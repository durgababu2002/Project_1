package com.example.control_plane;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Consumes periodic latency aggregates published by the load generator on the
 * {@code locust_aggregates} channel, feeding both the global {@link AggregateWindow}
 * and per-endpoint breakdowns.
 */
@Configuration
public class RedisAggregateListener implements MessageListener {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private AggregateWindow aggregateWindow;

    @Autowired(required = false)
    private SimpMessagingTemplate messagingTemplate;

    @Bean
    RedisMessageListenerContainer aggregateContainer(RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(this, new ChannelTopic("locust_aggregates"));
        return container;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String payload = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode root = objectMapper.readTree(payload);

            List<Long> latencies = parseLatencies(root.path("latencies"));
            long errorCount = root.path("error_count").asLong(0);
            long totalRequests = root.path("total_requests").asLong(0);
            long timestamp = root.path("timestamp").asLong(System.currentTimeMillis());

            aggregateWindow.addBatch(latencies, errorCount, totalRequests, timestamp);

            JsonNode endpointsNode = root.path("endpoints");
            if (endpointsNode.isObject()) {
                endpointsNode.properties().forEach(entry -> {
                    JsonNode epData = entry.getValue();
                    List<Long> epLatencies = parseLatencies(epData.path("latencies"));
                    long epErrors = epData.path("error_count").asLong(0);
                    long epTotal = epData.path("total_requests").asLong(0);
                    aggregateWindow.addEndpointBatch(entry.getKey(), epLatencies, epErrors, epTotal, timestamp);
                });
            }

            if (messagingTemplate != null) {
                messagingTemplate.convertAndSend(
                        "/topic/sla",
                        (Object) SlaStatusController.toFullPayload(aggregateWindow, 99.9));
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static List<Long> parseLatencies(JsonNode latencyArray) {
        List<Long> latencies = new ArrayList<>();
        if (latencyArray != null && latencyArray.isArray()) {
            for (JsonNode node : latencyArray) {
                latencies.add(node.asLong());
            }
        }
        return latencies;
    }
}