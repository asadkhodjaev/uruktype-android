package uz.localnote;

import java.util.Locale;

/** Conservative orthographic transliteration; original remains unchanged. */
final class UzbekCyrillic {
    static String convert(String original) {
        String s=original.replace('\u2018', '\u02bb').replace('\u2019','\u02bb')
            .replace('\u02bc','\u02bb').replace('‘','\u02bb').replace('’','\u02bb');
        String lower=s.toLowerCase(Locale.ROOT);
        StringBuilder out=new StringBuilder();
        for(int i=0;i<s.length();) {
            char c=s.charAt(i), l=lower.charAt(i);
            if(!((l>='a'&&l<='z')||l=='\u02bb'||l=='\'')){out.append(c);i++;continue;}
            boolean cap=Character.isUpperCase(c);
            String two=i+1<s.length()?lower.substring(i,i+2):"";
            String value=null;
            if(two.equals("o\u02bb")||two.equals("o'"))value="ў";
            else if(two.equals("g\u02bb")||two.equals("g'"))value="ғ";
            else if(two.equals("sh"))value="ш";
            else if(two.equals("ch"))value="ч";
            else if(two.equals("yo") && !(i+2<s.length() && (lower.charAt(i+2)=='\u02bb'||lower.charAt(i+2)=='\'')))value="ё";
            else if(two.equals("yu"))value="ю";
            else if(two.equals("ya"))value="я";
            else if(two.equals("ye"))value="е";
            if(value!=null){out.append(cap?value.toUpperCase(Locale.ROOT):value);i+=2;continue;}
            // Uzbek j, x, h and q are mapped explicitly; e depends on word position.
            switch(l){
                case 'a':value="а";break;case 'b':value="б";break;case 'c':value="ц";break;
                case 'd':value="д";break;case 'f':value="ф";break;case 'g':value="г";break;
                case 'h':value="ҳ";break;case 'i':value="и";break;case 'j':value="ж";break;
                case 'k':value="к";break;case 'l':value="л";break;case 'm':value="м";break;
                case 'n':value="н";break;case 'o':value="о";break;case 'p':value="п";break;
                case 'q':value="қ";break;case 'r':value="р";break;case 's':value="с";break;
                case 't':value="т";break;case 'u':value="у";break;case 'v':case 'w':value="в";break;
                case 'x':value="х";break;case 'y':value="й";break;case 'z':value="з";break;
                case 'e':
                    value=i==0||!Character.isLetter(lower.charAt(i-1))||"aiou".indexOf(lower.charAt(i-1))>=0?"э":"е";
                    break;
                default:value="ъ";break;
            }
            out.append(cap?value.toUpperCase(Locale.ROOT):value);i++;
        }
        return out.toString();
    }
}
