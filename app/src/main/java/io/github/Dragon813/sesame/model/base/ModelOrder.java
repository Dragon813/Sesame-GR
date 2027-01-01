package io.github.Dragon813.sesame.model.base;

import java.util.ArrayList;
import java.util.List;

import io.github.Dragon813.sesame.data.Model;
import io.github.Dragon813.sesame.model.extensions.ExtensionsHandle;
import io.github.Dragon813.sesame.model.normal.answerAI.AnswerAI;
import io.github.Dragon813.sesame.model.normal.base.BaseModel;
import io.github.Dragon813.sesame.model.task.antDodo.AntDodo;
import io.github.Dragon813.sesame.model.task.antFarm.AntFarm;
import io.github.Dragon813.sesame.model.task.antForest.AntForestV2;
import io.github.Dragon813.sesame.model.task.antMember.AntMember;
import io.github.Dragon813.sesame.model.task.antOcean.AntOcean;
import io.github.Dragon813.sesame.model.task.antOrchard.AntOrchard;
import io.github.Dragon813.sesame.model.task.antSports.AntSports;
import io.github.Dragon813.sesame.model.task.antStall.AntStall;
import io.github.Dragon813.sesame.model.task.friend.FriendModel;
import io.github.Dragon813.sesame.model.task.greenFinance.GreenFinance;
import io.github.Dragon813.sesame.model.task.greenplant.GreenPlant;
import io.github.Dragon813.sesame.model.task.digcash.DigCash;
import io.github.Dragon813.sesame.model.task.protectEcology.ProtectEcology;
import io.github.Dragon813.sesame.model.task.wanzhuan.WanzhuanAlipay;
import lombok.Getter;

public class ModelOrder {

    @Getter
    private static final List<Class<? extends Model>> clazzList = new ArrayList<>();

    static {
        clazzList.add(BaseModel.class);
        clazzList.add(AntForestV2.class);
        clazzList.add(AntFarm.class);
        clazzList.add(AntStall.class);
        clazzList.add(AntOrchard.class);
        clazzList.add(ProtectEcology.class);
        clazzList.add(AntDodo.class);
        clazzList.add(AntOcean.class);
        clazzList.add(AntSports.class);
        clazzList.add(AntMember.class);
        clazzList.add(GreenFinance.class);
        clazzList.add(FriendModel.class);
        clazzList.add(AnswerAI.class);
        clazzList.add(WanzhuanAlipay.class);
        clazzList.add(GreenPlant.class);
        clazzList.add(DigCash.class);

        ExtensionsHandle.handleAlphaRequest("ModelOrder", "addExtensionsClass", clazzList);
    }
}
