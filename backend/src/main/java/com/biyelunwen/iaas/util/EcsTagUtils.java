package com.biyelunwen.iaas.util;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

public final class EcsTagUtils {

    private static final int MAX_TAGS = 10;
    private static final int MAX_VALUE_LEN = 48;
    private static final Pattern TAG_KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{1,32}$");

    private EcsTagUtils() {
    }

    public static String validateAndSerialize(Map<String, String> rawTags, ObjectMapper objectMapper) {
        if (rawTags == null || rawTags.isEmpty()) {
            return null;
        }
        if (rawTags.size() > MAX_TAGS) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "单台云主机最多支持绑定 " + MAX_TAGS + " 个标签");
        }
        Map<String, String> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : rawTags.entrySet()) {
            String key = entry.getKey() != null ? entry.getKey().trim() : "";
            String value = entry.getValue() != null ? entry.getValue().trim() : "";
            if (!TAG_KEY_PATTERN.matcher(key).matches()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "标签键格式非法（仅支持 1-32 位字母/数字/._-）: " + key);
            }
            if (!StringUtils.hasText(value) || value.length() > MAX_VALUE_LEN) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "标签值不能为空且长度不能超过 " + MAX_VALUE_LEN + " 个字符 (key=" + key + ")");
            }
            normalized.put(key, value);
        }
        try {
            return objectMapper.writeValueAsString(normalized);
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "标签序列化失败: " + ex.getMessage());
        }
    }

    public static Map<String, String> parseTags(String tagsJson, ObjectMapper objectMapper) {
        if (!StringUtils.hasText(tagsJson)) {
            return Collections.emptyMap();
        }
        try {
            Map<String, String> parsed = objectMapper.readValue(
                    tagsJson, new TypeReference<LinkedHashMap<String, String>>() {});
            return parsed != null ? parsed : Collections.emptyMap();
        } catch (Exception ex) {
            return Collections.emptyMap();
        }
    }
}
