package io.github.Dragon813.sesame.model.task.friend;

import io.github.Dragon813.sesame.hook.ApplicationHook;

/**
 * 删除单向好友的 RPC：alipay.mobile.relation.handleFriendship（bizType=2）。
 */
public final class FriendManageRpcCall {

    private FriendManageRpcCall() {
    }

    public static String handleFriendship(String targetUserId, String alipayAccount) {
        String args = "[{\"alipayAccount\":\"" + (alipayAccount == null ? "" : alipayAccount)
                + "\",\"bizType\":\"2\",\"targetUserId\":\"" + targetUserId + "\"}]";
        return ApplicationHook.requestString("alipay.mobile.relation.handleFriendship", args);
    }
}
