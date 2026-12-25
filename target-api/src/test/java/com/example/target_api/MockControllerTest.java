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
    @SuppressWarnings("unchecked")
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
                    ResponseEntity<Object> list = controller.getProducts();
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

        List<MockController.Product> finalProducts = (List<MockController.Product>) controller.getProducts().getBody();
        assertThat(finalProducts).isNotNull();
        assertThat(finalProducts.size()).isLessThanOrEqualTo(MockController.MAX_PRODUCTS);
    }

    @Test
    void payloadCorruptionReturnsTruncatedJsonAndHeader() throws Exception {
        ChaosService chaos = new ChaosService(new SimpleMeterRegistry());
        MockController controller = new MockController(chaos);

        ChaosSpec spec = new ChaosSpec();
        spec.setType(ChaosService.PAYLOAD_CORRUPTION);
        spec.setDurationSeconds(30);
        spec.setRatePercent(100);
        chaos.inject(spec);

        ResponseEntity<Object> res = controller.getProducts();
        assertThat(res.getHeaders().getFirst("X-Chaos-Corrupted")).isEqualTo("true");
        assertThat(res.getBody()).isInstanceOf(String.class);
        assertThat((String) res.getBody()).contains("Truncated");
    }
}
