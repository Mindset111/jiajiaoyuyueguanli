package com.dao;

import com.entity.YonghuEntity;
import com.baomidou.mybatisplus.mapper.BaseMapper;
import java.util.List;
import java.util.Map;
import com.baomidou.mybatisplus.plugins.pagination.Pagination;

import org.apache.ibatis.annotations.Param;
import com.entity.view.YonghuView;

/**
 * 用户 Dao 接口
 *
 * @author 
 */
public interface YonghuDao extends BaseMapper<YonghuEntity> {

   List<YonghuView> selectListView(Pagination page,@Param("params")Map<String,Object> params);

   /**
    * 用户余额原子增减
    *
    * 与教师侧同理：交给数据库做 new_money = new_money + delta，
    * 避免"查出来、算一下、写回去"在并发下互相覆盖。
    *
    * @param id    用户主键
    * @param delta 变动金额，正数充值/退款、负数扣款
    * @return 受影响行数
    */
   int addMoney(@Param("id") Integer id, @Param("delta") Double delta);

}
