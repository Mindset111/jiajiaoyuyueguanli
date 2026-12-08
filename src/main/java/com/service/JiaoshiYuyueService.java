package com.service;

import com.baomidou.mybatisplus.service.IService;
import com.utils.PageUtils;
import com.entity.JiaoshiYuyueEntity;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import org.springframework.lang.Nullable;
import java.util.List;

/**
 * 预约信息 服务类
 */
public interface JiaoshiYuyueService extends IService<JiaoshiYuyueEntity> {

    /**
    * @param params 查询参数
    * @return 带分页的查询出来的数据
    */
     PageUtils queryPage(Map<String, Object> params);

    /**
     * 创建预约（事务边界落在 Service）
     *
     * 上层 Controller 的查重只能挡住串行场景，并发下两个请求可能同时通过查重。
     * 这里靠数据库唯一索引 uk_jiaoshi_yonghu_types 做最终兜底，
     * 冲突时捕获 DuplicateKeyException 并返回 false，不会产生重复预约单。
     *
     * @param jiaoshiYuyue 预约实体
     * @return true 创建成功，false 创建失败（重复预约或教师不存在）
     */
     boolean createYuyue(JiaoshiYuyueEntity jiaoshiYuyue);

    /**
     * 支付预约
     *
     * 状态推进和教师余额增加在同一个事务内完成：
     * 状态用 CAS 更新保证只推进一次（幂等），余额用原子 UPDATE 避免并发覆盖。
     *
     * @param yuyueId 预约主键
     * @return true 处理成功（含重复提交的幂等返回），false 预约或教师不存在
     */
     boolean receiving(Integer yuyueId);

    /**
     * 取消预约并退款
     *
     * @param yuyueId 预约主键
     * @param userId  当前登录用户主键
     * @return true 处理成功（含重复提交的幂等返回），false 预约不存在
     */
     boolean cancelYuyue(Integer yuyueId, Integer userId);

}