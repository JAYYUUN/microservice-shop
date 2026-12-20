package shop.product;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;

@Component
class ProductImages implements AutoCloseable {
    private static final int MAX_EDGE = 2048;
    private final String bucket;
    private final Path directory;
    private final S3Client s3;

    ProductImages(@Value("${PRODUCT_IMAGE_BUCKET:}") String bucket,
                  @Value("${PRODUCT_IMAGE_DIRECTORY:}") String directory) {
        this.bucket = bucket;
        this.directory = directory.isBlank() ? null : Path.of(directory);
        this.s3 = bucket.isBlank() ? null : S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(3)).socketTimeout(Duration.ofSeconds(8)))
                .overrideConfiguration(builder -> builder.apiCallTimeout(Duration.ofSeconds(20)))
                .build();
    }

    byte[] jpg(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > 2 * 1024 * 1024) {
            throw invalidImage();
        }
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(file.getBytes()))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw invalidImage();
            }
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (!(reader.getFormatName().equalsIgnoreCase("JPEG")
                        || reader.getFormatName().equalsIgnoreCase("PNG"))
                        || reader.getWidth(0) > MAX_EDGE || reader.getHeight(0) > MAX_EDGE) {
                    throw invalidImage();
                }
                var source = reader.read(0);
                var result = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
                var graphics = result.createGraphics();
                try {
                    graphics.drawImage(source, 0, 0, Color.WHITE, null);
                } finally {
                    graphics.dispose();
                }
                var output = new ByteArrayOutputStream();
                ImageIO.write(result, "JPEG", output);
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException error) {
            throw invalidImage();
        }
    }

    void save(String key, byte[] image) {
        try {
            if (s3 != null) {
                s3.putObject(request -> request.bucket(bucket).key(key).contentType("image/jpeg"),
                        RequestBody.fromBytes(image));
            } else if (directory != null) {
                Path destination = directory.resolve(key);
                Files.createDirectories(destination.getParent());
                Path temp = Files.createTempFile(destination.getParent(), "image-", ".tmp");
                try {
                    Files.write(temp, image);
                    Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temp);
                }
            } else {
                throw unavailable();
            }
        } catch (IOException | SdkException error) {
            throw unavailable();
        }
    }

    byte[] read(String key) {
        try {
            if (s3 != null) {
                return s3.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asByteArray();
            }
            if (directory != null) {
                return Files.readAllBytes(directory.resolve(key));
            }
            throw unavailable();
        } catch (IOException | SdkException error) {
            throw unavailable();
        }
    }

    private ApiError invalidImage() {
        return new ApiError(400, "INVALID_IMAGE", "2048px 이하, 2MB 이하의 JPEG 또는 PNG 사진을 선택해 주세요.");
    }

    private ApiError unavailable() {
        return new ApiError(503, "IMAGE_STORAGE_UNAVAILABLE", "상품 사진을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");
    }

    @Override
    public void close() {
        if (s3 != null) {
            s3.close();
        }
    }
}
