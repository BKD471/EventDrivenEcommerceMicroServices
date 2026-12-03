package com.forsaken.ecommerce.product.batch;

import com.forsaken.ecommerce.product.model.Product;
import com.forsaken.ecommerce.product.repository.IProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.scope.context.StepContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogExportTaskletTest {
    @Test void retryRegeneratesCompleteFileWithoutPreviousPodsScratchFile() throws Exception {
        var repository = mock(IProductRepository.class); var storage = mock(ProductFileStorage.class);
        when(repository.findPageAfterId(eq(0), any())).thenReturn(List.of(Product.builder().id(1).name("one").build()));
        when(repository.findPageAfterId(eq(1), any())).thenReturn(List.of());
        var files = new ArrayList<Path>(); var contents = new ArrayList<String>();
        doAnswer(call -> {
            Path file = call.getArgument(1); files.add(file); contents.add(Files.readString(file));
            if (files.size() == 1) throw new IllegalStateException("temporary object-store failure");
            return null;
        }).when(storage).upload(eq("exports/day.csv"), any());
        var job = new JobExecution(1L, new JobParametersBuilder().addString(CatalogBatchConfig.PARAM_UPLOAD_KEY, "exports/day.csv").toJobParameters());
        var step = job.createStepExecution("export");
        var tasklet = new CatalogExportTasklet(repository, storage, 10);
        var context = new ChunkContext(new StepContext(step));
        assertThrows(IllegalStateException.class, () -> tasklet.execute(new StepContribution(step), context));
        assertFalse(Files.exists(files.get(0)));
        tasklet.execute(new StepContribution(step), context);
        assertEquals(contents.get(0), contents.get(1));
        assertTrue(contents.get(1).startsWith(ProductCsv.HEADER));
        assertNotEquals(files.get(0), files.get(1));
        assertFalse(Files.exists(files.get(1)));
    }
}
