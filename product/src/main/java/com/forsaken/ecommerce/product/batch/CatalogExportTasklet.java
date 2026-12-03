package com.forsaken.ecommerce.product.batch;

import com.forsaken.ecommerce.product.repository.IProductRepository;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.data.domain.PageRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Streams a new export on each attempt; only a complete file is published to object storage. */
public class CatalogExportTasklet implements Tasklet {
    private final IProductRepository repository;
    private final ProductFileStorage storage;
    private final int pageSize;

    public CatalogExportTasklet(IProductRepository repository, ProductFileStorage storage, int pageSize) {
        this.repository = repository;
        this.storage = storage;
        this.pageSize = pageSize;
    }

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext context) throws Exception {
        final String key = context.getStepContext().getStepExecution().getJobParameters()
                .getString(CatalogBatchConfig.PARAM_UPLOAD_KEY);
        final var file = Files.createTempFile("catalog-export-", ".csv");
        try {
            try (var writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                writer.write(ProductCsv.HEADER);
                writer.newLine();
                int afterId = 0;
                while (true) {
                    final var products = repository.findPageAfterId(afterId, PageRequest.of(0, pageSize));
                    if (products.isEmpty()) break;
                    for (var product : products) {
                        writer.write(ProductCsv.format(product));
                        writer.newLine();
                    }
                    contribution.incrementWriteCount(products.size());
                    afterId = products.get(products.size() - 1).getId();
                }
            }
            storage.upload(key, file);
            return RepeatStatus.FINISHED;
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
