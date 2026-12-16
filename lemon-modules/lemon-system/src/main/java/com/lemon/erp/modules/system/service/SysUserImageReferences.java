package com.lemon.erp.modules.system.service;

import com.lemon.erp.framework.file.ImageRef;
import com.lemon.erp.framework.file.ImageReferences;
import com.lemon.erp.modules.system.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 用户头像（sys_user.avatar）中的公开图片 URL，迁移到对象存储时改写
 */
@Component
@RequiredArgsConstructor
public class SysUserImageReferences implements ImageReferences {

    private final SysUserMapper userMapper;

    @Override
    public List<ImageRef> listByPrefix(String prefix, String after, int limit) {
        return userMapper.selectAvatarRefs(prefix, after, limit);
    }

    @Override
    public long countByPrefix(String prefix) {
        return userMapper.countAvatarRefs(prefix);
    }

    @Override
    public void replaceUrl(String oldUrl, String newUrl) {
        userMapper.replaceAvatar(oldUrl, newUrl);
    }
}
