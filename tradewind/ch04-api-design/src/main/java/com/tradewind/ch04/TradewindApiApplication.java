package com.tradewind.ch04;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Entry point; also gives {@code @WebMvcTest} a configuration root. */
@SpringBootApplication
public class TradewindApiApplication {

    public static void main(String[] args) {
        org.springframework.boot.SpringApplication.run(TradewindApiApplication.class, args);
    }

    /** Wiring lives here (not in @Component scanning) so tests can swap Clock / id suppliers explicitly. */
    @org.springframework.context.annotation.Configuration
    public static class ApiConfig {
        @Bean
        OrderRepository orderRepository() {
            return new OrderRepository();
        }

        @Bean
        OrderService orderService(OrderRepository repo) {
            var published = new CopyOnWriteArrayList<CloudEvent>();
            Consumer<CloudEvent> sink = published::add; // swap for a Kafka producer via the outbox (ch05/ch06)
            return new OrderService(repo, Clock.systemUTC(), UUID::randomUUID, sink,
                    () -> UUID.randomUUID().toString());
        }
    }
}
