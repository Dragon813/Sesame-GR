package io.github.Dragon813.sesame.model.extensions;

import org.json.JSONObject;

import io.github.Dragon813.sesame.model.task.antMember.AntMember;

public class ExtensionsHandleAlpha {
    public static Object handleAlphaRequest(String type, String fun, Object data) {
        if ("antMember".equals(type) && "doMoreTask".equals(fun) && data instanceof JSONObject) {
            return AntMember.handleMoreTask((JSONObject) data);
        }
        return null;
    }
}