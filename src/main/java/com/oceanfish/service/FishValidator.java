package com.oceanfish.service;

import com.oceanfish.model.Fish;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 新增/修改前的集中校验。UI 和服务层共用，避免只靠界面拦截。
 */
public final class FishValidator {
    private static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,20}");

    private FishValidator() {
    }

    public static void validate(List<Fish> existing, Fish draft, String editingId)
            throws ValidationException {
        List<String> errors = new ArrayList<>();

        if (draft.id().isBlank()) {
            errors.add("编号不能为空");
        } else if (!ID_PATTERN.matcher(draft.id()).matches()) {
            errors.add("编号只能包含字母、数字、下划线或短横线，长度 1–20");
        } else {
            String key = draft.id().toLowerCase(Locale.ROOT);
            String editing = editingId == null ? null : editingId.toLowerCase(Locale.ROOT);
            boolean duplicated = existing.stream()
                    .anyMatch(fish -> fish.id().toLowerCase(Locale.ROOT).equals(key)
                            && !fish.id().toLowerCase(Locale.ROOT).equals(editing));
            if (duplicated) {
                errors.add("编号已存在：" + draft.id());
            }
        }

        if (draft.chineseName().isBlank()) {
            errors.add("中文名不能为空");
        } else if (draft.chineseName().length() > 60) {
            errors.add("中文名不能超过 60 个字符");
        }

        if (draft.scientificName().isBlank()) {
            errors.add("学名不能为空");
        } else if (draft.scientificName().length() > 120) {
            errors.add("学名不能超过 120 个字符");
        }

        if (draft.family().isBlank()) {
            errors.add("所属科不能为空");
        } else if (draft.family().length() > 40) {
            errors.add("所属科不能超过 40 个字符");
        }

        if (draft.habitat().isBlank()) {
            errors.add("主要生境不能为空");
        } else if (draft.habitat().length() > 40) {
            errors.add("主要生境不能超过 40 个字符");
        }

        if (draft.notes().length() > 2000) {
            errors.add("物种笔记不能超过 2000 个字符");
        }

        if (!draft.source().isBlank()) {
            if (draft.source().length() > 500) {
                errors.add("来源地址不能超过 500 个字符");
            } else {
                try {
                    URI uri = new URI(draft.source());
                    String scheme = uri.getScheme();
                    if (scheme == null
                            || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                            || uri.getHost() == null) {
                        errors.add("来源需为 http/https 网址，或留空");
                    }
                } catch (URISyntaxException ex) {
                    errors.add("来源地址格式不正确");
                }
            }
        }

        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
    }

    public static String nextId(List<Fish> existing) {
        int max = 0;
        for (Fish fish : existing) {
            String id = fish.id();
            if (id.length() > 1 && (id.charAt(0) == 'F' || id.charAt(0) == 'f')) {
                try {
                    max = Math.max(max, Integer.parseInt(id.substring(1)));
                } catch (NumberFormatException ignored) {
                    // 非 F+数字 的编号不参与自增
                }
            }
        }
        return String.format(Locale.ROOT, "F%04d", max + 1);
    }
}
