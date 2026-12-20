package shop.admin.products;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;
import shop.admin.FeatureClient;
import org.springframework.security.oauth2.jwt.Jwt;

@Controller
@RequestMapping("/products")
class ProductsController {
    private final FeatureClient clients;

    ProductsController(FeatureClient clients) {
        this.clients = clients;
    }

    record Product(String productId, String name, String description, String price, String status,
                   boolean hasImage, Integer quantity) {}
    record Products(List<Product> items, String nextBefore) {}
    record NewProduct(@NotNull UUID requestId, @NotBlank @Size(max = 200) String name,
                      @NotBlank @Size(max = 3000) String description, @NotNull @PositiveOrZero Long price,
                      @NotNull @PositiveOrZero Integer quantity) {}
    record Edit(@NotBlank @Size(max = 200) String name, @NotBlank @Size(max = 3000) String description,
                @NotNull @PositiveOrZero Long price) {}
    enum SaleStatus { ON_SALE, OFF_SALE }
    record Sale(SaleStatus status) {}

    @GetMapping
    String list(@AuthenticationPrincipal Jwt admin, @RequestParam(required = false) Long before, @RequestParam(defaultValue = "") String notice, Model model) {
        var page = clients.backend().get().uri(uri -> {
            uri.path("/api/v1/admin/products");
            if (before != null) uri.queryParam("before", before);
            return uri.build();
        }).headers(headers -> headers.setBearerAuth(admin.getTokenValue())).retrieve().body(Products.class);
        model.addAttribute("page", page);
        model.addAttribute("message", switch (notice) {
            case "created" -> "상품을 등록했어요.";
            case "edited" -> "상품 정보를 수정했어요.";
            case "paused" -> "판매를 중지했어요.";
            case "resumed" -> "판매를 재개했어요.";
            default -> null;
        });
        return "products/list";
    }

    @GetMapping("/new")
    String newProduct(Model model) {
        model.addAttribute("fields", new NewProduct(UUID.randomUUID(), "", "", null, null));
        return "products/form";
    }

    @PostMapping
    String register(@AuthenticationPrincipal Jwt admin, @Valid @ModelAttribute("fields") NewProduct input,
                    BindingResult validation, @RequestParam MultipartFile image, Model model) throws IOException {
        if (validation.hasErrors() || image.isEmpty()) {
            model.addAttribute("message", "상품 정보와 사진을 확인해 주세요.");
            return "products/form";
        }
        var multipart = new LinkedMultiValueMap<String, Object>();
        var productHeaders = new HttpHeaders();
        productHeaders.setContentType(MediaType.APPLICATION_JSON);
        multipart.add("product", new HttpEntity<>(input, productHeaders));
        var imageHeaders = new HttpHeaders();
        imageHeaders.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        imageHeaders.setContentDispositionFormData("image", "product-image");
        multipart.add("image", new HttpEntity<>(new ByteArrayResource(image.getBytes()), imageHeaders));
        try {
            clients.backend().post().uri("/api/v1/admin/products")
                    .headers(headers -> headers.setBearerAuth(admin.getTokenValue()))
                    .contentType(MediaType.MULTIPART_FORM_DATA).body(multipart).retrieve().toBodilessEntity();
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 401 || error.getStatusCode().value() == 403) throw error;
            model.addAttribute("message", "등록을 완료하지 못했어요. 같은 사진을 선택해 다시 시도해 주세요.");
            return "products/form";
        }
        return "redirect:/products?notice=created";
    }

    @GetMapping("/{id}/edit")
    String editPage(@AuthenticationPrincipal Jwt admin, @PathVariable long id, Model model) {
        var product = clients.backend().get().uri("/api/v1/admin/products/{id}", id)
                .headers(headers -> headers.setBearerAuth(admin.getTokenValue())).retrieve().body(Product.class);
        model.addAttribute("id", id);
        model.addAttribute("fields", new Edit(product.name(), product.description(), Long.valueOf(product.price())));
        return "products/form";
    }

    @PostMapping("/{id}/edit")
    String edit(@AuthenticationPrincipal Jwt admin, @PathVariable long id,
                @Valid @ModelAttribute("fields") Edit input, BindingResult validation, Model model) {
        if (validation.hasErrors()) {
            model.addAttribute("id", id);
            model.addAttribute("message", "상품 정보와 가격을 확인해 주세요.");
            return "products/form";
        }
        clients.backend().put().uri("/api/v1/admin/products/{id}", id)
                .headers(headers -> headers.setBearerAuth(admin.getTokenValue())).body(input).retrieve().toBodilessEntity();
        return "redirect:/products?notice=edited";
    }

    @PostMapping("/{id}/status")
    String setStatus(@AuthenticationPrincipal Jwt admin, @PathVariable long id,
                     @RequestParam SaleStatus status) {
        clients.backend().put().uri("/api/v1/admin/products/{id}/status", id)
                .headers(headers -> headers.setBearerAuth(admin.getTokenValue())).body(new Sale(status))
                .retrieve().toBodilessEntity();
        return "redirect:/products?notice=" + (status == SaleStatus.ON_SALE ? "resumed" : "paused");
    }

    @GetMapping("/{id}/image")
    ResponseEntity<byte[]> image(@AuthenticationPrincipal Jwt admin, @PathVariable long id) {
        byte[] bytes = clients.backend().get().uri("/api/v1/admin/products/{id}/image", id)
                .headers(headers -> headers.setBearerAuth(admin.getTokenValue())).retrieve().body(byte[].class);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore()).body(bytes);
    }
}
