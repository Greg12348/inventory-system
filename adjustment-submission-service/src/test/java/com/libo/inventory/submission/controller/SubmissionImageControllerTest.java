package com.libo.inventory.submission.controller;

import com.libo.inventory.common.storage.ObjectStorage;
import com.libo.inventory.submission.dto.AdjustmentSubmissionResponse;
import com.libo.inventory.submission.entity.AdjustmentSubmission;
import com.libo.inventory.submission.entity.SubmissionImage;
import com.libo.inventory.submission.repository.AdjustmentSubmissionRepository;
import com.libo.inventory.submission.repository.SubmissionImageRepository;
import com.libo.inventory.submission.security.EmployeeSecurityExtension;
import com.libo.inventory.submission.service.AdjustmentSubmissionService;
import com.libo.inventory.submission.service.SubmissionImageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(EmployeeSecurityExtension.class)
class SubmissionImageControllerTest {
    private final ObjectStorage storage = mock(ObjectStorage.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final AdjustmentSubmissionService submissions = mock(AdjustmentSubmissionService.class);
    private final AdjustmentSubmissionRepository requests = mock(AdjustmentSubmissionRepository.class);
    private final SubmissionImageRepository images = mock(SubmissionImageRepository.class);
    private final SubmissionImageService service = new SubmissionImageService(submissions, requests,
            images, java.util.Optional.of(storage), new TransactionTemplate(tx));

    private MockMultipartFile request() {
        return new MockMultipartFile("request", "", "application/json", """
                {"storeId":1,"productId":101,"requestType":"DAMAGE","quantity":1,"description":"Broken"}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private MockMultipartFile photo(String name) throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return new MockMultipartFile("images", name, "image/png", bytes.toByteArray());
    }

    @Test
    void uploadsBeforeStartingTransactionAndSavesInRequestOrder() throws Exception {
        var result = new AdjustmentSubmissionResponse();
        result.setRequestId(UUID.randomUUID());
        var parent = mock(AdjustmentSubmission.class);
        var transaction = new SimpleTransactionStatus();
        when(tx.getTransaction(any())).thenReturn(transaction);
        when(submissions.submit(any())).thenReturn(result);
        when(requests.getReferenceById(result.getRequestId())).thenReturn(parent);
        var mvc = MockMvcBuilders.standaloneSetup(new AdjustmentSubmissionController(submissions),
                new SubmissionImageController(service)).build();
        mvc.perform(multipart("/api/adjustment-requests").file(request())
                .file(photo("first.png")).file(photo("second.png"))).andExpect(status().isCreated());

        var order = inOrder(storage, tx, submissions, images);
        order.verify(storage, times(2)).upload(anyString(), any(), anyLong(), eq("image/png"));
        order.verify(tx).getTransaction(any());
        order.verify(submissions).submit(any());
        var saved = ArgumentCaptor.forClass(SubmissionImage.class);
        order.verify(images, times(2)).save(saved.capture());
        order.verify(tx).commit(transaction);
        var rows = saved.getAllValues();
        assertSame(parent, rows.getFirst().getSubmission());
        assertEquals("first.png", rows.getFirst().getFileName());
        assertEquals(1, rows.getFirst().getDisplayOrder());
        assertEquals(2, rows.getLast().getDisplayOrder());
    }

    @Test
    void invalidSecondFilePreventsAllUploads() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new SubmissionImageController(service)).build();
        mvc.perform(multipart("/api/adjustment-requests").file(request()).file(photo("ok.png"))
                .file(new MockMultipartFile("images", "fake.png", "image/png", new byte[]{1, 2})))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(storage, tx, submissions, images);
    }
}
