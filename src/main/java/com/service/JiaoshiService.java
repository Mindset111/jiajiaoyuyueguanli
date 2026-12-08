package com.service;

import com.baomidou.mybatisplus.service.IService;
import com.utils.PageUtils;
import com.entity.JiaoshiEntity;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import org.springframework.lang.Nullable;
import java.util.List;

/**
 * 教师 服务类
 */
public interface JiaoshiService extends IService<JiaoshiEntity> {

    /**
    * @param params 查询参数
    * @return 带分页的查询出来的数据
    */
     PageUtils queryPage(Map<String, Object> params);

    /**
     * 按主键查询教师，带 Redis 缓存
     *
     * 缓存的是实体而不是转换后的 View：字典转换依赖请求上下文里的内存字典表，
     * 属于纯内存操作，没必要进缓存，缓存到实体这一层复用率最高。
     *
     * @param id 教师主键
     * @return 教师实体，不存在时返回 null
     */
     JiaoshiEntity selectByIdCached(Integer id);

    /**
     * 教师余额原子增减
     *
     * 用数据库的 UPDATE ... SET new_money = new_money + ? 代替先查后改，
     * 避免两个请求同时读到旧余额、后写的覆盖先写的（丢失更新）。
     *
     * @param id    教师主键
     * @param delta 变动金额，正数为增加、负数为扣减
     * @return 受影响行数
     */
     int addMoney(Integer id, Double delta);
}