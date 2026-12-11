package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.biyelunwen.iaas.cloud.CloudKeyPairClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.dto.KeyPairCreateRequest;
import com.biyelunwen.iaas.dto.KeyPairImportRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudKeyPair;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudKeyPairMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.SshKeyPairUtils;
import com.biyelunwen.iaas.vo.KeyPairCreateVO;
import com.biyelunwen.iaas.vo.KeyPairVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class KeyPairService {

    private final CloudKeyPairMapper cloudKeyPairMapper;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudKeyPairClient cloudKeyPairClient;

    public List<KeyPairVO> listKeyPairs(String keyword) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<CloudKeyPair> wrapper = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq(CloudKeyPair::getUserId, currentUser.getUserId());
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like(CloudKeyPair::getName, trimmed)
                    .or().like(CloudKeyPair::getFingerprint, trimmed));
        }
        wrapper.orderByDesc(CloudKeyPair::getCreatedAt, CloudKeyPair::getId);

        List<CloudKeyPair> list = cloudKeyPairMapper.selectList(wrapper);
        if (list == null || list.isEmpty()) {
            return List.of();
        }

        Map<Long, String> usernameMap = resolveUsernames(list);
        Map<Long, Integer> boundCounts = resolveBoundEcsCounts(list);

        return list.stream()
                .map(kp -> toVO(kp, usernameMap.get(kp.getUserId()), boundCounts.getOrDefault(kp.getId(), 0)))
                .toList();
    }

    public KeyPairCreateVO createKeyPair(KeyPairCreateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        String name = request.getName().trim();
        ensureNameUnique(currentUser.getUserId(), name);

        SshKeyPairUtils.GeneratedKeyPair generated = SshKeyPairUtils.generateRsa2048(currentUser.getUsername() + "@iaas-lab");
        String cloudName = buildCloudKeypairName(currentUser.getUserId(), name);
        cloudKeyPairClient.registerPublicKey(cloudName, generated.publicKey());

        LocalDateTime now = LocalDateTime.now();
        CloudKeyPair entity = new CloudKeyPair();
        entity.setUserId(currentUser.getUserId());
        entity.setName(name);
        entity.setCloudKeypairName(cloudName);
        entity.setAlgorithm(generated.algorithm());
        entity.setPublicKey(generated.publicKey());
        entity.setFingerprint(generated.fingerprint());
        entity.setCreatedAt(now);
        cloudKeyPairMapper.insert(entity);

        return KeyPairCreateVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .name(entity.getName())
                .cloudKeypairName(entity.getCloudKeypairName())
                .algorithm(entity.getAlgorithm())
                .publicKey(entity.getPublicKey())
                .fingerprint(entity.getFingerprint())
                .privateKeyPem(generated.privateKeyPem())
                .downloadFilename(entity.getName() + ".pem")
                .createdAt(entity.getCreatedAt())
                .build();
    }

    public KeyPairVO importKeyPair(KeyPairImportRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        String name = request.getName().trim();
        ensureNameUnique(currentUser.getUserId(), name);

        SshKeyPairUtils.ParsedPublicKey parsed = SshKeyPairUtils.parseAndValidatePublicKey(request.getPublicKey());
        String cloudName = buildCloudKeypairName(currentUser.getUserId(), name);
        cloudKeyPairClient.registerPublicKey(cloudName, parsed.publicKey());

        LocalDateTime now = LocalDateTime.now();
        CloudKeyPair entity = new CloudKeyPair();
        entity.setUserId(currentUser.getUserId());
        entity.setName(name);
        entity.setCloudKeypairName(cloudName);
        entity.setAlgorithm(parsed.algorithm());
        entity.setPublicKey(parsed.publicKey());
        entity.setFingerprint(parsed.fingerprint());
        entity.setCreatedAt(now);
        cloudKeyPairMapper.insert(entity);

        return toVO(entity, currentUser.getUsername(), 0);
    }

    public void deleteKeyPair(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudKeyPair entity = cloudKeyPairMapper.selectById(id);
        if (entity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "密钥对不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(entity.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权删除其他用户的密钥对");
        }
        cloudKeyPairClient.deleteKeyPair(entity.getCloudKeypairName());
        cloudKeyPairMapper.deleteById(id);
    }

    private void ensureNameUnique(Long userId, String name) {
        Long count = cloudKeyPairMapper.selectCount(
                new LambdaQueryWrapper<CloudKeyPair>()
                        .eq(CloudKeyPair::getUserId, userId)
                        .eq(CloudKeyPair::getName, name)
        );
        if (count != null && count > 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "密钥对名称已存在: " + name);
        }
    }

    private String buildCloudKeypairName(Long userId, String name) {
        String raw = "iaas-u" + userId + "-" + name;
        return raw.length() <= 64 ? raw : raw.substring(0, 64);
    }

    private Map<Long, String> resolveUsernames(List<CloudKeyPair> keyPairs) {
        List<Long> userIds = keyPairs.stream().map(CloudKeyPair::getUserId).distinct().toList();
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        if (users == null || users.isEmpty()) {
            return Map.of();
        }
        return users.stream().collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }

    private Map<Long, Integer> resolveBoundEcsCounts(List<CloudKeyPair> keyPairs) {
        List<Long> ids = keyPairs.stream().map(CloudKeyPair::getId).toList();
        List<CloudEcsInstance> instances = cloudEcsInstanceMapper.selectList(
                new LambdaQueryWrapper<CloudEcsInstance>()
                        .in(CloudEcsInstance::getKeypairId, ids)
                        .ne(CloudEcsInstance::getStatus, "DELETED")
        );
        Map<Long, Integer> counts = new HashMap<>();
        if (instances != null) {
            for (CloudEcsInstance ecs : instances) {
                if (ecs.getKeypairId() != null) {
                    counts.merge(ecs.getKeypairId(), 1, Integer::sum);
                }
            }
        }
        return counts;
    }

    private KeyPairVO toVO(CloudKeyPair entity, String ownerUsername, int boundEcsCount) {
        return KeyPairVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .ownerUsername(ownerUsername)
                .name(entity.getName())
                .cloudKeypairName(entity.getCloudKeypairName())
                .algorithm(entity.getAlgorithm())
                .publicKey(entity.getPublicKey())
                .fingerprint(entity.getFingerprint())
                .boundEcsCount(boundEcsCount)
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
