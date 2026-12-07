package com.smartmail.server.service;

import com.smartmail.server.config.NativeServerProperties;
import com.smartmail.server.repository.NativeMailRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DeliveryWorker {
    private static final Logger log = LoggerFactory.getLogger(DeliveryWorker.class);

    private final NativeMailRepository repository;
    private final DeliveryService deliveryService;
    private final NativeServerProperties properties;

    public DeliveryWorker(NativeMailRepository repository, DeliveryService deliveryService,
                          NativeServerProperties properties) {
        this.repository = repository;
        this.deliveryService = deliveryService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${smartmail.server.delivery.poll-ms:3000}")
    public void poll() {
        if ("disabled".equalsIgnoreCase(properties.getDelivery().getMode().trim())) return;
        long now = System.currentTimeMillis();
        repository.requeueStaleDelivering(now - Math.max(1000, properties.getDelivery().getLeaseMs()), now);
        for (var submission : repository.listDue(now, 10)) {
            try {
                deliveryService.deliver(submission);
            } catch (RuntimeException ex) {
                log.error("Unexpected outbound delivery failure for {}", submission.id(), ex);
            }
        }
    }
}
