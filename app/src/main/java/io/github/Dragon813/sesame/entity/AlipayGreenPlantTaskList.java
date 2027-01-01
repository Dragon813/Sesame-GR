package io.github.Dragon813.sesame.entity;

import java.util.ArrayList;
import java.util.List;

/**
 * 养绿植（会员绿植）任务列表：任务代码 → 界面显示名。
 * 来源：2027-01 真机抓包 queryPlantTaskList。
 */
public class AlipayGreenPlantTaskList extends IdAndName {
    private static List<AlipayGreenPlantTaskList> list;

    public AlipayGreenPlantTaskList(String i, String n) {
        id = i;
        name = n;
    }

    public static List<AlipayGreenPlantTaskList> getList() {
        if (list == null) {
            list = new ArrayList<>();
            list.add(new AlipayGreenPlantTaskList("GUANG_TASK", "浏览精选商品赚水滴(200g)"));
            list.add(new AlipayGreenPlantTaskList("PLANT_SUBSCRIBE_TASK", "订阅提醒每日领水滴(1500g)"));
            list.add(new AlipayGreenPlantTaskList("ORDER", "下1单必拿大额水滴(8800g)"));
            list.add(new AlipayGreenPlantTaskList("TASKSOUSUO", "搜索下单赚巨额水滴(9000g)"));
            list.add(new AlipayGreenPlantTaskList("SQHP", "大促五折起(5000g)"));
            list.add(new AlipayGreenPlantTaskList("AFTZC", "1分购体脂秤得水滴"));
            list.add(new AlipayGreenPlantTaskList("MEMBER_POINT", "消耗300积分兑换水滴(1000g)"));
        }
        return list;
    }
}
