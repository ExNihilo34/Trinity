package trinity;

import com.google.gson.JsonObject;
import static trinity.Util.obj;

/** One vocabulary for the local scene renderer, API, and desktop prompt feedback. */
final class ScenePreset {
    private ScenePreset(){}
    static final String[] WHALE={"whale","whales","humpback","cetacean","leviathan"};
    static final String[] SPACE={"cosmos","cosmic","space","galaxy","galaxies","nebula","planet","planets","saturn","orbit","interstellar","astronaut","universe","celestial","deep space","solar system"};
    static final String[] CITY={"city","cityscape","skyline","downtown","urban","metropolis","skyscrapers","buildings","tokyo","cyberpunk"};
    static final String[] OCEAN={"sea","ocean","beach","coast","coastal","waves","wave","marine","lighthouse","sailboat","cliffs","shore","island","seascape"};
    static final String[] FOREST={"forest","woods","woodland","woodlands","jungle","grove","pine","pine trees"};
    static final String[] MOUNTAIN={"mountains","mountain","alpine","landscape","lake","lakes","aurora","northern lights","borealis","southern lights"};
    static JsonObject terms(){
        return obj("whale",WHALE,"space",SPACE,"city",CITY,"ocean",OCEAN,"forest",FOREST,"mountain",MOUNTAIN);
    }
    static String label(String prompt,String negative){
        String words=StudioArt.normalize(prompt==null?"":prompt);
        String exclude=StudioArt.normalize(negative==null?"":negative);
        boolean whale=StudioArt.matches(words,exclude,WHALE);
        if(StudioArt.matches(words,exclude,SPACE))return whale?"Whale in space":"Outer space";
        if(StudioArt.matches(words,exclude,CITY))return "City skyline";
        if(whale)return "Whale at sea";
        if(StudioArt.matches(words,exclude,OCEAN))return "Coastal scene";
        if(StudioArt.matches(words,exclude,FOREST))return "Forest";
        if(StudioArt.matches(words,exclude,MOUNTAIN))return "Mountain lake";
        return "";
    }
}
