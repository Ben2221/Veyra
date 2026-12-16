package com.veyra.catalog.category;

import com.veyra.platform.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "categories")
public class Category {

    @Id
    private UUID id;
    private String name;
    private String slug;
    @Column(updatable = false)
    private Instant createdAt;
    private Instant updatedAt;
    @Version
    private Long version;

    protected Category() {
    }

    Category(String name, String slug) {
        this.id = Ids.next();
        this.createdAt = Instant.now();
        change(name, slug);
    }

    final void change(String newName, String newSlug) {
        this.name = newName;
        this.slug = newSlug;
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getSlug() {
        return slug;
    }
}
