package com.dao;

import com.entity.JiaoshiYuyueEntity;
import com.baomidou.mybatisplus.mapper.BaseMapper;
import java.util.List;
import java.util.Map;
import com.baomidou.mybatisplus.plugins.pagination.Pagination;

import org.apache.ibatis.annotations.Param;
import com.entity.view.JiaoshiYuyueView;

/**
 * 预约信息 Dao 接口
 *
 * @author 
 */
public interface JiaoshiYuyueDao extends BaseMapper<JiaoshiYuyueEntity> {

   List<JiaoshiYuyueView> selectListView(Pagination page,@Param("params")Map<String,Object> params);

   /**
    * 把预约状态置为已支付，仅当当前不是已支付时生效
    *
    * 用 UPDATE ... WHERE types != 104 做状态机推进，
    * 影响行数为 1 才说明本次是"首次支付"，为 0 说明已经被别的请求处理过。
    * 这是并发下做幂等的关键：判断和修改合成一条原子 SQL，中间不留窗口。
    *
    * @param id 预约主键
    * @return 受影响行数，1 表示本次推进成功
    */
   int markPaid(@Param("id") Integer id);

   /**
    * 把预约状态置为已取消，仅当当前不是已取消时生效
    *
    * @param id 预约主键
    * @return 受影响行数，1 表示本次推进成功
    */
   int markCancelled(@Param("id") Integer id);

}
