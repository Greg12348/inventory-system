package com.libo.inventory.submission.service;

import com.libo.inventory.common.storage.ConditionalOnImageStorageEnabled;
import com.libo.inventory.common.storage.ObjectStorage;
import com.libo.inventory.submission.dto.AdjustmentSubmissionRequest;
import com.libo.inventory.submission.dto.AdjustmentSubmissionResponse;
import com.libo.inventory.submission.entity.SubmissionImage;
import com.libo.inventory.submission.repository.AdjustmentSubmissionRepository;
import com.libo.inventory.submission.repository.SubmissionImageRepository;
import com.libo.inventory.submission.security.CurrentEmployee;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@ConditionalOnImageStorageEnabled
@RequiredArgsConstructor
public class SubmissionImageService {
    private final AdjustmentSubmissionService submissions;
    private final AdjustmentSubmissionRepository requests;
    private final SubmissionImageRepository images;
    private final Optional<ObjectStorage> objectStorage;
    private final TransactionTemplate transactions;

    public AdjustmentSubmissionResponse submit(AdjustmentSubmissionRequest request, List<MultipartFile> files) {
        CurrentEmployee.requireStore(request.getStoreId());
        if (files.isEmpty()) {
            return submissions.submit(request);
        }
        if (files.size() > 5) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At most five images are allowed");
        }

        // Validate the entire request before uploading any file.
        var uploads = files.stream().map(SubmissionImageService::validate).toList();
        var storage = objectStorage.orElseThrow(() -> new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Image storage is not configured"));
        for (var upload : uploads) {
            try (var input = upload.file().getInputStream()) {
                storage.upload(upload.key(), input, upload.file().getSize(), upload.type());
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot read upload", e);
            }
        }

        // The existing submission save joins this transaction. No storage I/O holds a DB connection.
        return transactions.execute(status -> {
            var result = submissions.submit(request);
            var parent = requests.getReferenceById(result.getRequestId());
            int position = 1;
            for (var upload : uploads) {
                images.save(new SubmissionImage(parent, position++, upload.key(), upload.name(),
                        upload.type(), upload.file().getSize()));
            }
            return result;
        });
    }

    private record Upload(MultipartFile file, String key, String name, String type) {}

    private static Upload validate(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank() || name.length() > 255 || file.isEmpty()
                || file.getSize() > 5L * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid image name or size");
        }
        // Read the actual image header, independent of the client-supplied MIME type.
        try (var stream = file.getInputStream(); var input = new MemoryCacheImageInputStream(stream)) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unrecognized image");
            }
            var reader = readers.next();
            try {
                String type = switch (reader.getFormatName().toUpperCase(java.util.Locale.ROOT)) {
                    case "JPEG" -> "image/jpeg";
                    case "PNG" -> "image/png";
                    default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected JPEG or PNG");
                };
                reader.setInput(input);
                reader.getWidth(0);
                reader.getHeight(0);
                return new Upload(file, "submissions/" + UUID.randomUUID(), name, type);
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid image header", e);
        }
    }
}
