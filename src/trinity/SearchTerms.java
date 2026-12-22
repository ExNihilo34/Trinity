package trinity;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Local search only. Never rewrite the display name, the saved value or the model identifier. */
final class SearchTerms {
    private static final Pattern ACCENT=Pattern.compile("\\p{M}+");
    private static final Pattern BY=Pattern.compile("(?<=\\d)\\s*[x×]\\s*(?=\\d)");
    private static final Pattern SEP=Pattern.compile("[^\\p{L}\\p{N}]+");
    private SearchTerms(){}

    static String normalize(String text){
        String value=Normalizer.normalize(text==null?"":text,Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        value=ACCENT.matcher(value).replaceAll("");
        // Preserve the order of the dimensions, even when other words may be in any order.
        value=BY.matcher(value).replaceAll("x");
        return SEP.matcher(value).replaceAll(" ").trim();
    }
    static String modelWords(String filename){
        String words=normalize(filename);
        return words+" "+words.replace(" ","");
    }
    static String[] terms(String query){
        String words=normalize(query);
        return words.isEmpty()?new String[0]:words.split(" ");
    }
    static boolean matches(String query,String text){
        return matches(terms(query),text);
    }
    static boolean matches(String[] query,String text){
        if(query.length==0)return true;
        String searchable=normalize(text);
        for(String part:query)if(!searchable.contains(part))return false;
        return true;
    }
}
