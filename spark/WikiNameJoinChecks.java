public class WikiNameJoinChecks {
    static String entity(String type,String name,String artist,String kind) {
        String[] e=new String[17];
        java.util.Arrays.fill(e,"");
        e[2]=type;
        e[4]=name;
        e[5]=artist;
        e[7]=kind;
        return String.join("\t",e);
    }
    static String wiki(String title,String categories,String artists) {
        String[] w=new String[15];
        java.util.Arrays.fill(w,"");
        w[1]=title;
        w[7]=artists;
        w[9]=categories;
        return String.join("\t",w);
    }
    static void check(boolean value) {if(!value)throw new AssertionError();
    }
    public static void main(String[] args) {
        check(!WikiNameJoin.candidate(entity("artist","Fresh","","Person"),wiki("Fresh (band)","English musical groups","" )).contains("artist"));
        check(!WikiNameJoin.candidate(entity("artist","Fresh","","Group"),wiki("Fresh (band)","English musical groups","")).isEmpty());
        check(!WikiNameJoin.candidate(entity("release-group","Discovery","Daft Punk","Album"),wiki("Discovery (Daft Punk album)","2001 albums","Daft Punk")).isEmpty());
        check(WikiNameJoin.candidate(entity("release-group","Discovery","Daft Punk","Album"),wiki("Discovery (album)","2001 albums","Other Artist")).isEmpty());
        check(WikiNameJoin.candidate(entity("artist","It","","Person"),wiki("It (musician)","Musicians","")).isEmpty());
        check(WikiNameJoin.birthYear("William Russell (February 26, 1905 ? August 9, 1992) was a composer.").equals("1905"));
        check(WikiNameJoin.birthYear("Flemming Rasmussen (born 1 January 1958) was a producer.").equals("1958"));
        String[] conflict=entity("artist","Bill Russell","","Person").split("\\t",-1);
        conflict[15]="1949";
        String[] article=wiki("Bill Russell (composer)","American composers","").split("\\t",-1);
        article[10]="William Russell (February 26, 1905 ? August 9, 1992) was a composer.";
        check(WikiNameJoin.birthConflict(String.join("\t",conflict),String.join("\t",article)));
        System.out.println("WikiNameJoinChecks passed: artist type, title, artist credit and short names");
    }
}
