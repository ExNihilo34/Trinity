package trinity;

import java.util.Arrays;
import javax.swing.*;
import javax.swing.undo.UndoManager;
import static trinity.NativeTheme.key;

/** In-memory workflow drafts. Never put prompt text in a settings file, undo log or network request. */
final class PromptDrafts {
    private final JTextArea prompt;
    private final JTextField seed,negative;
    private final UndoManager edits;
    private final Draft[] drafts=new Draft[4];
    private int current=-1;

    private static class Draft {
        final String text,seed,negative,example;
        final int caret;
        Draft(String text,String seed,String negative,String example,int caret){
            this.text=text;this.seed=seed;this.negative=negative;this.example=example;this.caret=caret;
        }
    }
    PromptDrafts(JTextArea prompt,JTextField seed,JTextField negative) {
        this.prompt=prompt;this.seed=seed;this.negative=negative;
        edits=installHistory(prompt);
    }
    static UndoManager installHistory(JTextArea prompt){
        UndoManager edits=new UndoManager();
        boolean[] previousPrivate={prompt.getDocument().getLength()>2000 || NativeClient.confidential(prompt.getText())};
        edits.setLimit(80);
        prompt.getDocument().addUndoableEditListener(e->{
            boolean sensitive=prompt.getDocument().getLength()>2000 || NativeClient.confidential(prompt.getText());
            if(previousPrivate[0] || sensitive)edits.discardAllEdits();
            else edits.addEdit(e.getEdit());
            previousPrivate[0]=sensitive;
        });
        key(prompt,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("control Z"),"Undo prompt",()->{
            if(prompt.isEditable() && edits.canUndo())edits.undo();
        });
        Runnable redo=()->{if(prompt.isEditable() && edits.canRedo())edits.redo();};
        key(prompt,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("control Y"),"Redo prompt",redo);
        key(prompt,JComponent.WHEN_FOCUSED,KeyStroke.getKeyStroke("control shift Z"),"Redo prompt change",redo);
        return edits;
    }
    private static String safe(String text){
        return text.length()<=2000 && !NativeClient.confidential(text)?text:"";
    }
    String switchTo(int workflow,String lastExample,String initial){
        if(workflow==current)return lastExample;
        if(current>=0){
            String number=seed.getText().trim();
            drafts[current]=new Draft(safe(prompt.getText()),number.matches("[0-9]{1,10}")?number:"",
                    safe(negative.getText()),safe(lastExample),prompt.getCaretPosition());
        }
        current=workflow;
        Draft saved=drafts[workflow];
        prompt.setText(saved==null?initial:saved.text);
        seed.setText(saved==null?"":saved.seed);
        negative.setText(saved==null?"":saved.negative);
        prompt.setCaretPosition(saved==null?0:Math.min(saved.caret,prompt.getDocument().getLength()));
        edits.discardAllEdits();
        return saved==null?initial:saved.example;
    }
    void clear(){Arrays.fill(drafts,null);edits.discardAllEdits();current=-1;}
}
