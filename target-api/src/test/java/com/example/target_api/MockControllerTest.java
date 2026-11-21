package com.example.target_api;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class MockControllerTest {

    @Test
    void concurrentCreateAndGetNeverExceedsMaxProducts() throws Exception {
        MockController controller = new MockController(new ChaosService(new SimpleMeterRegistry()));
        int workers = 50;
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < workers; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                start.await();
                for (int j = 0; j < 5; j++) {
                    MockController.Product p = new MockController.Product();
                    p.setName("Item-" + idx + "-" + j);
                    p.setPrice(10.0 + j);
                    controller.createProduct(p);
                    ResponseEntity<List<MockController.Product>> list = controller.getProducts();
                    assertThat(list.getBody()).isNotNull();
                }
                return null;
            }));
        }

        start.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdownNow();

        List<MockController.Product> finalProducts = controller.getProducts().getBody();
        assertThat(finalProducts).isNotNull();
        assertThat(finalProducts.size()).isLessThanOrEqualTo(MockController.MAX_PRODUCTS);
    }
}
