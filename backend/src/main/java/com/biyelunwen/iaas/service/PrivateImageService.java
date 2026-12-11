package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.biyelunwen.iaas.cloud.CloudPrivateImageClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.dto.PrivateImageCreateRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudPrivateImage;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudPrivateImageMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.PrivateImageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PrivateImageService {

    private static final Set<String> DELETING_BLOCKED_IMAGE_STATUSES = Set.of("CREATING", "SAVING");
    private static final List<String> IN_FLIGHT_ECS_STATUSES = List.of("CREATING", "REINSTALLING", "CHANGING_OS");

    private final CloudPrivateImageMapper cloudPrivateImageMapper;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudPrivateImageClient cloudPrivateImageClient;

    public List<PrivateImageVO> listPrivateImages() {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        QueryWrapper<CloudPrivateImage> wrapper = new QueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq("user_id", currentUser.getUserId());
        }
        wrapper.orderByDesc("created_at").orderByDesc("id");

        List<CloudPrivateImage> images = cloudPrivateImageMapper.selectList(wrapper);
        if (images == null || images.isEmpty()) {
            return List.of();
        }
        Map<Long, String> usernames = resolveUsernames(images);
        return images.stream()
                .map(img -> toVO(img, usernames.get(img.getUserId())))
                .toList();
    }

    public PrivateImageVO createPrivateImage(PrivateImageCreateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(request.getEcsId());
        if (ecs == null || "DELETED".equals(ecs.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "源云主机不存在");
        }
        if (!isAdmin && !currentUser.getUserId().equals(ecs.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权基于其他用户的云主机制作私有镜像");
        }
        if (!"STOPPED".equals(ecs.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "为保证系统盘数据一致性，请先关闭云主机后再制作私有镜像（当前状态: " + ecs.getStatus() + "）");
        }

        String name = request.getName().trim();
        String description = StringUtils.hasText(request.getDescription()) ? request.getDescription().trim() : null;
        String cloudImageId = cloudPrivateImageClient.createImageFromEcs(ecs.getCloudInstanceId(), name, description);

        int minDiskGb = Math.max(40, ecs.getSystemDiskGb() != null ? ecs.getSystemDiskGb() : 40);
        String osType = deriveOsType(ecs.getImageId());
        LocalDateTime now = LocalDateTime.now();

        CloudPrivateImage image = new CloudPrivateImage();
        image.setUserId(ecs.getUserId());
        image.setSourceEcsId(ecs.getId());
        image.setSourceEcsName(ecs.getInstanceName());
        image.setCloudImageId(cloudImageId);
        image.setName(name);
        image.setDescription(description);
        image.setOsType(osType);
        image.setMinDiskGb(minDiskGb);
        image.setSizeMb((long) minDiskGb * 1024L);
        image.setStatus("ACTIVE");
        image.setCreatedAt(now);
        image.setUpdatedAt(now);
        cloudPrivateImageMapper.insert(image);

        return toVO(image, currentUser.getUsername());
    }

    public void deletePrivateImage(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        CloudPrivateImage image = cloudPrivateImageMapper.selectById(id);
        if (image == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "私有镜像不存在");
        }
        if (!isAdmin && !currentUser.getUserId().equals(image.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权删除其他用户的私有镜像");
        }
        if (image.getStatus() != null && DELETING_BLOCKED_IMAGE_STATUSES.contains(image.getStatus().toUpperCase(Locale.ROOT))) {
            throw new BusinessException(ErrorCode.CONFLICT, "私有镜像正在创建或保存中，暂不可删除");
        }

        Long inFlightCount = cloudEcsInstanceMapper.selectCount(
                new QueryWrapper<CloudEcsInstance>()
                        .eq("image_id", image.getCloudImageId())
                        .in("status", IN_FLIGHT_ECS_STATUSES)
        );
        if (inFlightCount != null && inFlightCount > 0) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "当前存在正在使用该私有镜像的在途云主机任务，请待任务完成后再删除");
        }

        cloudPrivateImageClient.deletePrivateImage(image.getCloudImageId());
        cloudPrivateImageMapper.deleteById(id);
    }

    private String deriveOsType(String sourceImageId) {
        if (StringUtils.hasText(sourceImageId)
                && sourceImageId.toLowerCase(Locale.ROOT).contains("win")) {
            return "Windows";
        }
        return "Linux";
    }

    private Map<Long, String> resolveUsernames(List<CloudPrivateImage> images) {
        if (sysUserMapper == null) {
            return Map.of();
        }
        List<Long> userIds = images.stream().map(CloudPrivateImage::getUserId).filter(Objects::nonNull).distinct().toList();
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        return users != null ? users.stream().collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a)) : Map.of();
    }

    private PrivateImageVO toVO(CloudPrivateImage img, String ownerUsername) {
        return PrivateImageVO.builder()
                .id(img.getId())
                .userId(img.getUserId())
                .ownerUsername(ownerUsername)
                .sourceEcsId(img.getSourceEcsId())
                .sourceEcsName(img.getSourceEcsName())
                .cloudImageId(img.getCloudImageId())
                .name(img.getName())
                .description(img.getDescription())
                .osType(img.getOsType())
                .minDiskGb(img.getMinDiskGb())
                .sizeMb(img.getSizeMb())
                .status(img.getStatus())
                .createdAt(img.getCreatedAt())
                .updatedAt(img.getUpdatedAt())
                .build();
    }
}
