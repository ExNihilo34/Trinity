package trinity;

import javax.swing.*;

public final class PromptDraftsTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void shortcut(JTextArea view,String key){
        Object name=view.getInputMap().get(KeyStroke.getKeyStroke(key));
        view.getActionMap().get(name).actionPerformed(null);
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            JTextArea text=new JTextArea();
            JTextField seed=new JTextField(),negative=new JTextField();
            PromptDrafts drafts=new PromptDrafts(text,seed,negative);
            drafts.switchTo(0,"","");
            text.setText("Sunlit ocean");
            text.append(" at dawn");
            shortcut(text,"control Z");check(text.getText().equals("Sunlit ocean"));
            shortcut(text,"control Y");check(text.getText().equals("Sunlit ocean at dawn"));
            text.setCaretPosition(4);
            seed.setText("0");negative.setText("clouds");
            check(drafts.switchTo(1,"","Watercolor").equals("Watercolor"));
            check(text.getText().equals("Watercolor") && seed.getText().isEmpty() && negative.getText().isEmpty());
            shortcut(text,"control Z");check(text.getText().equals("Watercolor"));
            text.setText("Soft pencil");seed.setText("18");
            drafts.switchTo(0,"Watercolor","");
            check(text.getText().equals("Sunlit ocean at dawn") && text.getCaretPosition()==4);
            check(seed.getText().equals("0") && negative.getText().equals("clouds"));
            drafts.switchTo(1,"","Other");check(text.getText().equals("Soft pencil") && seed.getText().equals("18"));
            drafts.clear();
            drafts.switchTo(0,"","");check(text.getText().isEmpty() && seed.getText().isEmpty());
            text.setText("password=");
            text.setText("");
            shortcut(text,"control Z");check(text.getText().isEmpty());
            text.setText("A new scene");shortcut(text,"control Z");check(text.getText().isEmpty());
        });
        System.out.println("Workflow drafts, seed zero, negative prompt, caret position, undo, redo and close passed.");
    }
}
