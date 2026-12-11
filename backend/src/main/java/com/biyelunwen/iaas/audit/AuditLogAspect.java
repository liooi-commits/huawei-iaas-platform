package com.biyelunwen.iaas.audit;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindingResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class AuditLogAspect {

    private static final int MAX_PARAMS_LEN = 2000;
    private static final int MAX_ERROR_LEN = 500;
    private static final Pattern SENSITIVE_KEY_PATTERN = Pattern.compile(
            "^(ak|sk)$|.*(password|admin_?pass|new_?pass|secret|token|access_?key|secret_?key|private_?key|public_?key).*",
            Pattern.CASE_INSENSITIVE
    );

    private final SysAuditLogMapper sysAuditLogMapper;
    private final ObjectMapper objectMapper;

    @Around("@annotation(auditLog)")
    public Object around(ProceedingJoinPoint joinPoint, AuditLog auditLog) throws Throwable {
        long startNs = System.nanoTime();
        UserSession initialUser = UserContextHolder.get();
        HttpServletRequest request = currentRequest();

        String status = "SUCCESS";
        int responseCode = 200;
        String errorMsg = null;

        try {
            return joinPoint.proceed();
        } catch (Throwable ex) {
            status = "FAIL";
            responseCode = ex instanceof BusinessException be ? be.getCode() : 500;
            errorMsg = truncate(ex.getMessage(), MAX_ERROR_LEN);
            throw ex;
        } finally {
            long costMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
            UserSession currentUser = UserContextHolder.get();
            UserSession actor = currentUser != null ? currentUser : initialUser;

            SysAuditLog record = new SysAuditLog();
            record.setModule(auditLog.module());
            record.setAction(auditLog.action());
            record.setStatus(status);
            record.setResponseCode(responseCode);
            record.setErrorMsg(errorMsg);
            record.setCostMs(costMs);
            record.setCreatedAt(LocalDateTime.now());

            if (actor != null) {
                record.setUserId(actor.getUserId());
                record.setUsername(actor.getUsername());
            } else {
                record.setUsername(extractUsernameFallback(joinPoint.getArgs()));
            }

            if (request != null) {
                record.setRequestMethod(request.getMethod());
                record.setRequestUri(request.getRequestURI());
                record.setClientIp(resolveClientIp(request));
            } else {
                record.setRequestMethod("INTERNAL");
                record.setRequestUri(joinPoint.getSignature().toShortString());
            }

            record.setRequestParams(sanitizeArgs(joinPoint.getArgs()));

            try {
                sysAuditLogMapper.insert(record);
            } catch (Exception persistEx) {
                log.warn("Failed to persist audit log for module={}, action={}: {}",
                        auditLog.module(), auditLog.action(), persistEx.getMessage());
            }
        }
    }

    public String sanitizeArgs(Object[] args) {
        if (args == null || args.length == 0) {
            return "[]";
        }
        List<Object> filtered = new ArrayList<>();
        for (Object arg : args) {
            if (arg == null
                    || arg instanceof HttpServletRequest
                    || arg instanceof HttpServletResponse
                    || arg instanceof BindingResult) {
                continue;
            }
            if (arg instanceof MultipartFile file) {
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("fileName", file.getOriginalFilename());
                meta.put("size", file.getSize());
                meta.put("contentType", file.getContentType());
                filtered.add(meta);
                continue;
            }
            if (arg instanceof InputStream) {
                filtered.add("[InputStream]");
                continue;
            }
            filtered.add(arg);
        }
        if (filtered.isEmpty()) {
            return "[]";
        }
        try {
            JsonNode tree = objectMapper.valueToTree(filtered.size() == 1 ? filtered.get(0) : filtered);
            maskSensitiveNodes(tree);
            String json = objectMapper.writeValueAsString(tree);
            return truncate(json, MAX_PARAMS_LEN);
        } catch (Exception ex) {
            return "[unserializable]";
        }
    }

    private void maskSensitiveNodes(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node instanceof ObjectNode objectNode) {
            Iterator<Map.Entry<String, JsonNode>> fields = objectNode.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String fieldName = entry.getKey();
                JsonNode value = entry.getValue();
                if (isSensitiveKey(fieldName)) {
                    objectNode.set(fieldName, TextNode.valueOf("***"));
                } else if ("userData".equalsIgnoreCase(fieldName) && value != null && value.isTextual()
                        && value.asText().length() > 120) {
                    objectNode.set(fieldName, TextNode.valueOf("[userData length=" + value.asText().length() + "]"));
                } else {
                    maskSensitiveNodes(value);
                }
            }
        } else if (node instanceof ArrayNode arrayNode) {
            for (JsonNode child : arrayNode) {
                maskSensitiveNodes(child);
            }
        }
    }

    private boolean isSensitiveKey(String key) {
        if (!StringUtils.hasText(key)) {
            return false;
        }
        return SENSITIVE_KEY_PATTERN.matcher(key).matches();
    }

    private String extractUsernameFallback(Object[] args) {
        if (args == null) {
            return null;
        }
        try {
            for (Object arg : args) {
                if (arg == null) {
                    continue;
                }
                JsonNode node = objectMapper.valueToTree(arg);
                if (node.hasNonNull("username")) {
                    return node.get("username").asText();
                }
            }
        } catch (Exception ignored) {
            // Best-effort fallback only
        }
        return null;
    }

    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        return null;
    }

    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp)) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }

    private String truncate(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength);
    }
}
