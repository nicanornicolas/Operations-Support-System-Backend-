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

        List<MenuItem> allMenus =
                repository.findByIsActiveTrueOrderBySortOrderAsc();

        if (allMenus.isEmpty()) {
            return Collections.emptyList();
        }
     
        Map<Long, List<MenuItem>> grouped =
                allMenus.stream()
                        .collect(Collectors.groupingBy(menu ->
                                menu.getParentId() == null ? 0L : menu.getParentId()
                        ));

        List<MenuItem> rootMenus = grouped.get(0L);

        if (rootMenus == null) {
            return Collections.emptyList();
        }
  
        return rootMenus.stream()
                .map(root -> buildTree(root, grouped))
                .sorted(Comparator.comparing(MenuResponse::getSortOrder))
                .toList();
    }

    private MenuResponse buildTree(MenuItem parent,Map<Long, List<MenuItem>> grouped)
    {
        List<MenuItem> children = grouped.get(parent.getIdxno());

        List<MenuResponse> childResponses = Collections.emptyList();

        if (children != null && !children.isEmpty()) {
            childResponses = children.stream()
                    .map(child -> buildTree(child, grouped))
                    .sorted(Comparator.comparing(MenuResponse::getSortOrder))
                    .toList();
        }

        return MenuResponse.builder()
                .idxno(parent.getIdxno())  
                .label(parent.getLabel())
                .route(parent.getRoute())
                .icon(parent.getIcon())
                .sortOrder(parent.getSortOrder())
                .children(childResponses)
                .build();
    }
}