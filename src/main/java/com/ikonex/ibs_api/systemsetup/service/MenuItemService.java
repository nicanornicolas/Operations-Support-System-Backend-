package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.systemsetup.dto.MenuResponse;
import com.ikonex.ibs_api.systemsetup.entity.MenuItem;
import com.ikonex.ibs_api.systemsetup.repository.MenuItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class MenuItemService {

    private final MenuItemRepository repository;

    public List<MenuResponse> getFullMenuTree() {

        // Load all active menus sorted
        List<MenuItem> allMenus =
                repository.findByIsActiveTrueOrderBySortOrderAsc();

        if (allMenus.isEmpty()) {
            return Collections.emptyList();
        }

        // Group by parent_id (treat null as 0)
        Map<Long, List<MenuItem>> grouped =
                allMenus.stream()
                        .collect(Collectors.groupingBy(menu ->
                                menu.getParentId() == null ? 0L : menu.getParentId()
                        ));

        // Root menus are those with parent_id = 0
        List<MenuItem> rootMenus = grouped.get(0L);

        if (rootMenus == null) {
            return Collections.emptyList();
        }

        // Build full recursive tree
        return rootMenus.stream()
                .map(root -> buildTree(root, grouped))
                .sorted(Comparator.comparing(MenuResponse::getSortOrder))
                .toList();
    }

    private MenuResponse buildTree(MenuItem parent,
                                   Map<Long, List<MenuItem>> grouped) {

        List<MenuItem> children = grouped.get(parent.getIdxno());

        List<MenuResponse> childResponses = Collections.emptyList();

        if (children != null && !children.isEmpty()) {
            childResponses = children.stream()
                    .map(child -> buildTree(child, grouped))
                    .sorted(Comparator.comparing(MenuResponse::getSortOrder))
                    .toList();
        }

        return MenuResponse.builder()
                .label(parent.getLabel())
                .route(parent.getRoute())
                .icon(parent.getIcon())
                .sortOrder(parent.getSortOrder())
                .children(childResponses)
                .build();
    }
}