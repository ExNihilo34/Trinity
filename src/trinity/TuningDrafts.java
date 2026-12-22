package trinity;

/** In-memory numeric settings for each workflow and renderer. Only valid
 * guidance numbers are retained so arbitrary field contents never migrate. */
final class TuningDrafts {
    private static final class Values {
        final Integer steps;
        final String guidance,strength;
        Values(NativeOptions controls){
            steps=(Integer)controls.steps.getSelectedItem();
            strength=(String)controls.strength.getSelectedItem();
            String text=controls.cfg.getText().trim();
            String safe="7";
            try{
                if(text.length()<=24){
                    NativeOptions.guidance(text);
                    safe=text;
                }
            }catch(Problem ignored){/* Do not carry invalid values into the next run. */}
            guidance=safe;
        }
    }
    private final Values[][] saved=new Values[4][3];
    private int workflow=-1,renderer=-1;
    void save(NativeOptions controls){
        if(workflow>=0)saved[workflow][renderer]=new Values(controls);
    }
    void load(NativeOptions controls,int mode,int engine){
        workflow=mode;renderer=engine;
        Values v=saved[mode][engine];
        boolean local=engine==2;
        int steps=local?(mode==2?12:16):20;
        String strength=mode==3?(local?"35%":engine==1?"40%":"80%"):
                mode==2 && local?"35%":mode==1 && engine==1?"55%":"50%";
        controls.steps.setSelectedItem(v==null?steps:v.steps);
        controls.strength.setSelectedItem(v==null?strength:v.strength);
        controls.cfg.setText(v==null?(mode==2 && engine==1?"5":"7"):v.guidance);
    }
}
