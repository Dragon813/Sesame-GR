package io.github.Dragon813.sesame.entity;

/**
 * 支付宝群（好友模块群好友来源的可选项）。
 */
public class AlipayGroup extends IdAndName {

    private final int memberCount;

    public AlipayGroup(String id, String name, int memberCount) {
        this.id = id;
        this.name = name;
        this.memberCount = memberCount;
    }

    public int getMemberCount() {
        return memberCount;
    }
}
