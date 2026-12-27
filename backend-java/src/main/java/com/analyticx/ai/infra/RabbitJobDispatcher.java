package com.analyticx.ai.infra;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Service;

import com.analyticx.ai.exception.UpstreamUnavailableException;

@Service
@ConditionalOnProperty(name = "analyticx.infra.rabbit.enabled", havingValue = "true")
public class RabbitJobDispatcher implements JobDispatcher {

    public static final String EXCHANGE_NAME = "analyticx.jobs.exchange";
    public static final String QUEUE_NAME = "analyticx.jobs.queue";
    public static final String ROUTING_KEY = "analyticx.jobs.submit";
    public static final String DLX_NAME = "analyticx.jobs.dlx";
    public static final String DLQ_NAME = "analyticx.jobs.dlq";

    private static final Logger log = LoggerFactory.getLogger(RabbitJobDispatcher.class);

    private final RabbitTemplate rabbitTemplate;
    private final JobExecutionHandler executionHandler;

    public RabbitJobDispatcher(RabbitTemplate rabbitTemplate, JobExecutionHandler executionHandler) {
        this.rabbitTemplate = rabbitTemplate;
        this.executionHandler = executionHandler;
    }

    @Override
    public void dispatch(String jobId, int priority) {
        try {
            rabbitTemplate.convertAndSend(EXCHANGE_NAME, ROUTING_KEY, jobId, message -> {
                message.getMessageProperties().setPriority(Math.min(10, Math.max(1, priority)));
                message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                return message;
            });
        } catch (Exception ex) {
            log.error("Failed publishing job {} to RabbitMQ: {}", jobId, ex.getMessage());
            throw new UpstreamUnavailableException("RABBITMQ", "Background queue broker is temporarily unavailable.");
        }
    }

    @Override
    public long currentQueueDepth() {
        return 0L;
    }

    @RabbitListener(queues = QUEUE_NAME)
    public void onMessage(String jobId) {
        executionHandler.processJob(jobId);
    }

    @Configuration
    @ConditionalOnProperty(name = "analyticx.infra.rabbit.enabled", havingValue = "true")
    public static class RabbitTopologyConfig {

        @Bean
        DirectExchange jobsExchange() {
            return new DirectExchange(EXCHANGE_NAME, true, false);
        }

        @Bean
        DirectExchange deadLetterExchange() {
            return new DirectExchange(DLX_NAME, true, false);
        }

        @Bean
        Queue jobsQueue() {
            return QueueBuilder.durable(QUEUE_NAME)
                .withArguments(Map.of(
                    "x-max-priority", 10,
                    "x-dead-letter-exchange", DLX_NAME,
                    "x-dead-letter-routing-key", DLQ_NAME
                ))
                .build();
        }

        @Bean
        Queue deadLetterQueue() {
            return QueueBuilder.durable(DLQ_NAME).build();
        }

        @Bean
        Binding jobsBinding(Queue jobsQueue, DirectExchange jobsExchange) {
            return BindingBuilder.bind(jobsQueue).to(jobsExchange).with(ROUTING_KEY);
        }

        @Bean
        Binding dlqBinding(Queue deadLetterQueue, DirectExchange deadLetterExchange) {
            return BindingBuilder.bind(deadLetterQueue).to(deadLetterExchange).with(DLQ_NAME);
        }
    }
}
