package com.ikonex.ibs_api.config;

import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;
import jakarta.persistence.metamodel.EntityType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class EntityTableCollisionValidator {
    private final EntityManagerFactory entityManagerFactory;

    @PostConstruct
    public void validateAtStartup() {
        int collisions = countDuplicatePhysicalTables();
        if (collisions > 0) {
            log.warn("Detected {} duplicate JPA physical table mapping collision(s)", collisions);
        } else {
            log.info("Detected 0 duplicate JPA physical table mapping collisions");
        }
    }

    public int countDuplicatePhysicalTables() {
        Map<String, List<String>> entitiesByTable = entityManagerFactory.getMetamodel().getEntities().stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        this::physicalTableName,
                        TreeMap::new,
                        java.util.stream.Collectors.mapping(entityType -> entityType.getJavaType().getName(), java.util.stream.Collectors.toList())
                ));

        int collisions = 0;
        for (Map.Entry<String, List<String>> entry : entitiesByTable.entrySet()) {
            if (entry.getValue().size() > 1) {
                collisions++;
                log.warn("JPA table mapping collision table={} entities={}", entry.getKey(), entry.getValue());
            }
        }
        return collisions;
    }

    private String physicalTableName(EntityType<?> entityType) {
        Table table = entityType.getJavaType().getAnnotation(Table.class);
        if (table != null && !table.name().isBlank()) {
            return table.name();
        }
        return entityType.getName();
    }
}
