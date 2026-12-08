package com.service.impl;

import com.utils.StringUtil;
import com.service.DictionaryService;
import com.utils.ClazzDiff;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.lang.reflect.Field;
import java.util.*;
import com.baomidou.mybatisplus.plugins.Page;
import com.baomidou.mybatisplus.service.impl.ServiceImpl;
import org.springframework.transaction.annotation.Transactional;
import com.utils.PageUtils;
import com.utils.Query;
import org.springframework.web.context.ContextLoader;
import javax.servlet.ServletContext;
import javax.servlet.http.HttpServletRequest;
import org.springframework.lang.Nullable;
import org.springframework.util.Assert;
import com.dao.JiaoshiDao;
import com.entity.JiaoshiEntity;
import com.service.JiaoshiService;
import com.entity.view.JiaoshiView;
import com.utils.CacheService;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 教师 服务实现类
 */
@Service("jiaoshiService")
@Transactional
public class JiaoshiServiceImpl extends ServiceImpl<JiaoshiDao, JiaoshiEntity> implements JiaoshiService {

    /** 教师详情缓存 key 前缀 */
    private static final String CACHE_KEY_DETAIL = "jiaoshi:detail:";

    /** 教师详情缓存有效期：30 分钟，叠加随机抖动，避免批量 key 同时失效 */
    private static final long CACHE_TTL_DETAIL = 1800L;

    @Autowired
    private CacheService cacheService;

    @Override
    public PageUtils queryPage(Map<String,Object> params) {
        Page<JiaoshiView> page =new Query<JiaoshiView>(params).getPage();
        page.setRecords(baseMapper.selectListView(page,params));
        return new PageUtils(page);
    }

    @Override
    public JiaoshiEntity selectByIdCached(Integer id) {
        if (id == null) {
            return null;
        }
        return cacheService.getOrLoad(
                CACHE_KEY_DETAIL + id,
                CACHE_TTL_DETAIL,
                JiaoshiEntity.class,
                () -> selectById(id)
        );
    }

    @Override
    public int addMoney(Integer id, Double delta) {
        if (id == null || delta == null) {
            return 0;
        }
        int rows = baseMapper.addMoney(id, delta);
        // 余额变了，详情缓存必须失效，否则下次读到的还是旧余额
        cacheService.delete(CACHE_KEY_DETAIL + id);
        return rows;
    }

}
