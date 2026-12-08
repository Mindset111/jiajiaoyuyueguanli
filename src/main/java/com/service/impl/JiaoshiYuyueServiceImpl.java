package com.service.impl;

import com.utils.StringUtil;
import com.service.DictionaryService;
import com.utils.ClazzDiff;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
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
import com.dao.JiaoshiYuyueDao;
import com.entity.JiaoshiYuyueEntity;
import com.entity.JiaoshiEntity;
import com.service.JiaoshiYuyueService;
import com.service.JiaoshiService;
import com.service.YonghuService;
import com.entity.view.JiaoshiYuyueView;

/**
 * 预约信息 服务实现类
 */
@Service("jiaoshiYuyueService")
@Transactional
public class JiaoshiYuyueServiceImpl extends ServiceImpl<JiaoshiYuyueDao, JiaoshiYuyueEntity> implements JiaoshiYuyueService {

    @Autowired
    private JiaoshiService jiaoshiService;

    @Autowired
    private YonghuService yonghuService;

    @Override
    public PageUtils queryPage(Map<String,Object> params) {
        Page<JiaoshiYuyueView> page =new Query<JiaoshiYuyueView>(params).getPage();
        page.setRecords(baseMapper.selectListView(page,params));
        return new PageUtils(page);
    }

    /**
     * 创建预约
     *
     * 并发控制分两层：
     * 1. Controller 先查一次，命中重复直接返回友好提示，挡住绝大多数串行重复提交；
     * 2. 真正兜底的是表上的联合唯一索引，两个请求同时通过第 1 层时，
     *    只有一条能插入成功，另一条抛 DuplicateKeyException，在这里转成 false。
     *
     * 事务边界放在 Service 而不是 Controller：Controller 上没有代理，
     * 加 @Transactional 也不生效，这是很多人踩过的坑。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean createYuyue(JiaoshiYuyueEntity jiaoshiYuyue) {
        if (jiaoshiYuyue == null
                || jiaoshiYuyue.getJiaoshiId() == null
                || jiaoshiYuyue.getYonghuId() == null) {
            return false;
        }
        // 教师必须存在，否则会插出一条指向不存在教师的脏预约
        JiaoshiEntity jiaoshi = jiaoshiService.selectByIdCached(jiaoshiYuyue.getJiaoshiId());
        if (jiaoshi == null) {
            return false;
        }

        jiaoshiYuyue.setJiaoshiYuyueYesnoTypes(1);
        jiaoshiYuyue.setInsertTime(new Date());
        jiaoshiYuyue.setCreateTime(new Date());
        try {
            return insert(jiaoshiYuyue);
        } catch (DuplicateKeyException e) {
            // 并发下被唯一索引拦下：说明另一个请求已经插入了同一条预约
            return false;
        }
    }

    /**
     * 支付预约
     *
     * markPaid 是 CAS 更新（UPDATE ... WHERE types != 104），返回 0 说明这单已经支付过，
     * 直接按幂等返回成功，不再重复给教师加钱。这样用户连点两次、或者网络重试，都不会重复入账。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean receiving(Integer yuyueId) {
        if (yuyueId == null) {
            return false;
        }
        JiaoshiYuyueEntity yuyue = selectById(yuyueId);
        if (yuyue == null) {
            return false;
        }
        JiaoshiEntity jiaoshi = jiaoshiService.selectByIdCached(yuyue.getJiaoshiId());
        if (jiaoshi == null) {
            return false;
        }

        // 状态推进失败 = 已支付过，幂等返回
        if (baseMapper.markPaid(yuyueId) == 0) {
            return true;
        }

        Double money = jiaoshi.getJiaoshiMone() == null ? 0D : jiaoshi.getJiaoshiMone();
        // 原子加钱，不先查再写，避免与其它入账请求互相覆盖
        jiaoshiService.addMoney(jiaoshi.getId(), money);
        return true;
    }

    /**
     * 取消预约并退款
     *
     * 同样用 CAS 把状态推进到已取消，只有第一次调用能拿到 affected rows = 1，
     * 重复点击取消不会重复退钱。退款走原子 UPDATE，不存在"读到旧余额再写回"的问题。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean cancelYuyue(Integer yuyueId, Integer userId) {
        if (yuyueId == null || userId == null) {
            return false;
        }
        JiaoshiYuyueEntity yuyue = selectById(yuyueId);
        if (yuyue == null) {
            return false;
        }
        JiaoshiEntity jiaoshi = jiaoshiService.selectByIdCached(yuyue.getJiaoshiId());
        if (jiaoshi == null) {
            return false;
        }

        if (baseMapper.markCancelled(yuyueId) == 0) {
            return true;
        }

        Double money = jiaoshi.getJiaoshiMone() == null ? 0D : jiaoshi.getJiaoshiMone();
        yonghuService.addMoney(userId, money);
        return true;
    }

}
