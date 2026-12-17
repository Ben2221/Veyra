package com.veyra.catalog.category;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class CategoryController {

    record CategoryRequest(@NotBlank @Size(max = 100) String name,
            @NotNull @Size(max = 100) @Pattern(regexp = "[a-z0-9]+(-[a-z0-9]+)*",
                    message = "must contain lower-case words joined by hyphens") String slug) {
    }

    private final CategoryService categories;

    CategoryController(CategoryService categories) {
        this.categories = categories;
    }

    @GetMapping("/categories")
    List<CategoryResponse> list() {
        return categories.list();
    }

    @PostMapping("/admin/categories")
    @ResponseStatus(HttpStatus.CREATED)
    CategoryResponse create(@AuthenticationPrincipal Jwt token, @Valid @RequestBody CategoryRequest request) {
        return categories.create(UUID.fromString(token.getSubject()), request.name(), request.slug());
    }

    @PutMapping("/admin/categories/{id}")
    CategoryResponse update(@AuthenticationPrincipal Jwt token, @PathVariable UUID id,
            @Valid @RequestBody CategoryRequest request) {
        return categories.update(UUID.fromString(token.getSubject()), id, request.name(), request.slug());
    }

    @DeleteMapping("/admin/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        categories.delete(UUID.fromString(token.getSubject()), id);
    }
}
