package com.dao;

import com.entity.JiaoshiEntity;
import com.baomidou.mybatisplus.mapper.BaseMapper;
import java.util.List;
import java.util.Map;
import com.baomidou.mybatisplus.plugins.pagination.Pagination;

import org.apache.ibatis.annotations.Param;
import com.entity.view.JiaoshiView;

/**
 * 教师 Dao 接口
 *
 * @author 
 */
public interface JiaoshiDao extends BaseMapper<JiaoshiEntity> {

   List<JiaoshiView> selectListView(Pagination page,@Param("params")Map<String,Object> params);

   /**
    * 教师余额原子增减
    *
    * 直接在数据库侧做 new_money = new_money + delta，
    * 由 InnoDB 行锁保证同一行的更新串行执行，避免应用层"查出来、算一下、写回去"的丢失更新。
    *
    * @param id    教师主键
    * @param delta 变动金额，正数增加、负数扣减
    * @return 受影响行数
    */
   int addMoney(@Param("id") Integer id, @Param("delta") Double delta);

}
