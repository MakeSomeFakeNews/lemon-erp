package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.data.ConcurrentInsert;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.modules.system.entity.SysUserSetting;
import com.lemon.erp.modules.system.mapper.SysUserSettingMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 用户的个人设置（界面设置等）：按设置项保存 JSON 对象，只读写当前登录用户自己的。
 * 只在登录后读取一次（随 /auth/info 返回），按 (user_id, setting_key, tenant_id) 唯一索引查询，不另加缓存。
 * <p>
 * 列表设置（issue #160：隐藏列、列宽、列顺序、自定义视图）每个页面一行，设置项标识为 {@code table:页面标识}，
 * 与其他设置项分开校验和计数；前端登录后一次读取全部（{@link #tableSettings}），修改后防抖保存单个页面
 */
@Service
@RequiredArgsConstructor
public class UserSettingService {

    /** 界面设置：主题、主题色、布局、多标签页、紧凑模式等，由前端解析 */
    public static final String UI = "ui";

    /** 列表设置的设置项标识前缀，后接页面标识（前端 useColumns 的 storageKey） */
    public static final String TABLE_PREFIX = "table:";

    private static final Pattern KEY_PATTERN = Pattern.compile("[a-z][a-zA-Z0-9_]{0,31}");
    /** 页面标识：字母、数字、- _ .，与前缀合计不超过 setting_key 的 64 个字符 */
    private static final Pattern PAGE_PATTERN = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,57}");
    /** 单项设置序列化后的最大长度（字符） */
    static final int MAX_LENGTH = 8000;
    /** 每个用户最多的设置项数（不含列表设置） */
    static final int MAX_KEYS = 20;
    /** 单个页面的列表设置（含多套视图）序列化后的最大长度（字符），setting_value 为 TEXT */
    static final int MAX_TABLE_LENGTH = 16000;
    /** 每个用户最多保存列表设置的页面数 */
    static final int MAX_TABLE_PAGES = 300;

    private final ConcurrentInsert concurrentInsert;
    private final SysUserSettingMapper settingMapper;
    private final ObjectMapper objectMapper;

    /** 当前用户的某项设置，没有保存过时为 null */
    public Map<String, Object> get(String key) {
        checkKey(key);
        return find(SecurityUtils.getUserId(), key);
    }

    /** 保存当前用户的某项设置（整体替换） */
    public void save(String key, Map<String, Object> value) {
        checkKey(key);
        write(key, value, MAX_LENGTH, false);
    }

    /**
     * 当前用户全部页面的列表设置（登录后前端读取一次并缓存），键为页面标识；只查询设置项标识和内容，
     * 按 (user_id, setting_key) 唯一索引的前缀范围读取
     */
    public Map<String, Map<String, Object>> tableSettings() {
        List<SysUserSetting> rows = settingMapper.selectList(Wrappers.<SysUserSetting>lambdaQuery()
                .select(SysUserSetting::getSettingKey, SysUserSetting::getSettingValue)
                .eq(SysUserSetting::getUserId, SecurityUtils.getUserId())
                .likeRight(SysUserSetting::getSettingKey, TABLE_PREFIX));
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (SysUserSetting row : rows) {
            Map<String, Object> value = parse(row.getSettingValue());
            if (value != null) {
                result.put(row.getSettingKey().substring(TABLE_PREFIX.length()), value);
            }
        }
        return result;
    }

    /** 保存当前用户某个页面的列表设置（整体替换） */
    public void saveTable(String page, Map<String, Object> value) {
        write(tableKey(page), value, MAX_TABLE_LENGTH, true);
    }

    /** 删除当前用户某个页面的列表设置（恢复默认且没有自定义视图时） */
    public void deleteTable(String page) {
        settingMapper.delete(Wrappers.<SysUserSetting>lambdaQuery()
                .eq(SysUserSetting::getUserId, SecurityUtils.getUserId()).eq(SysUserSetting::getSettingKey, tableKey(page)));
    }

    /**
     * @param table 是否为列表设置：与其他设置项分开计数
     */
    private void write(String key, Map<String, Object> value, int maxLength, boolean table) {
        if (value == null) {
            throw new BizException("system.error.userSettingRequired");
        }
        String json = objectMapper.writeValueAsString(value);
        if (json.length() > maxLength) {
            throw new BizException("system.error.userSettingTooLarge", String.valueOf(maxLength));
        }
        Long userId = SecurityUtils.getUserId();
        if (updateValue(userId, key, json) > 0) {
            return;
        }
        LambdaQueryWrapper<SysUserSetting> count = Wrappers.<SysUserSetting>lambdaQuery().eq(SysUserSetting::getUserId, userId);
        if (table) {
            count.likeRight(SysUserSetting::getSettingKey, TABLE_PREFIX);
        } else {
            count.notLikeRight(SysUserSetting::getSettingKey, TABLE_PREFIX);
        }
        int max = table ? MAX_TABLE_PAGES : MAX_KEYS;
        if (settingMapper.selectCount(count) >= max) {
            throw new BizException(table ? "system.error.tableSettingTooMany" : "system.error.userSettingTooMany", String.valueOf(max));
        }
        SysUserSetting setting = new SysUserSetting();
        setting.setUserId(userId);
        setting.setSettingKey(key);
        setting.setSettingValue(json);
        try {
            concurrentInsert.execute(setting, settingMapper::insert);
        } catch (DuplicateKeyException e) {
            // 同一用户的两次保存同时到达：另一次已插入，改为更新
            updateValue(userId, key, json);
        }
    }

    /** 删除用户时一并删除其设置 */
    void deleteByUsers(Collection<Long> userIds) {
        if (!userIds.isEmpty()) {
            settingMapper.delete(Wrappers.<SysUserSetting>lambdaQuery().in(SysUserSetting::getUserId, userIds));
        }
    }

    Map<String, Object> find(Long userId, String key) {
        SysUserSetting setting = settingMapper.selectOne(Wrappers.<SysUserSetting>lambdaQuery()
                .eq(SysUserSetting::getUserId, userId).eq(SysUserSetting::getSettingKey, key));
        return setting == null ? null : parse(setting.getSettingValue());
    }

    private Map<String, Object> parse(String json) {
        if (json == null) {
            return null;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> value = objectMapper.readValue(json, LinkedHashMap.class);
            return value;
        } catch (RuntimeException e) {
            // 内容损坏（如直接改库）时当作没有保存过，前端使用默认值
            return null;
        }
    }

    private int updateValue(Long userId, String key, String json) {
        SysUserSetting update = new SysUserSetting();
        update.setSettingValue(json);
        return settingMapper.update(update, Wrappers.<SysUserSetting>lambdaUpdate()
                .eq(SysUserSetting::getUserId, userId).eq(SysUserSetting::getSettingKey, key));
    }

    private static String tableKey(String page) {
        if (page == null || !PAGE_PATTERN.matcher(page).matches()) {
            throw new BizException("system.error.userSettingKeyInvalid");
        }
        return TABLE_PREFIX + page;
    }

    private static void checkKey(String key) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw new BizException("system.error.userSettingKeyInvalid");
        }
    }
}
