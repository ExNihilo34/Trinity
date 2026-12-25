package trinity;

import com.google.gson.*;
import static trinity.Util.*;

/** Explicitly allowlist the settings that can be shown in this session's history.
 * Never copy prompts, input IDs, media, peer details, file paths or learned coefficients. */
final class RenderRecipe {
    private RenderRecipe(){}
    static JsonObject capture(JsonObject spec,JsonObject profile){
        String mode=str(spec,"mode",""),renderer=str(spec,"renderer","");
        boolean grade=renderer.equals("grade"),movie=mode.equals("video-to-video");
        if(grade)renderer="java";
        String model="java",route=renderer;
        if("local".equals(renderer)){
            model=str(spec,"poolModel","");
            route=str(spec,"poolMode","local");
        }else if("comfy".equals(renderer)){
            model=mode.endsWith("-to-video")?"wan":str(spec,"resolvedCheckpoint",str(spec,"checkpoint",""));
        }
        JsonObject result=obj("mode",mode,"renderer",renderer,"model",model,"route",route);
        for(String field:new String[]{"width","height","seed","steps","cfg","strength","frames","fps","segments","ai_restyle","stabilize"}){
            if(!spec.has(field))continue;
            if(movie && field.matches("width|height|frames|fps|segments"))continue;
            result.add(field,spec.get(field));
        }
        if(profile!=null && profile.has("appearance"))result.addProperty("color_mix",num(profile,"color_mix",100));
        if(profile!=null && profile.has("subject") && "local".equals(renderer))
            result.addProperty("subject_redraw",num(profile,"subject_redraw",40));
        return result;
    }
}