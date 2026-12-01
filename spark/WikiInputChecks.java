import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.io.*;
import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.Path;
import org.apache.hadoop.io.compress.BZip2Codec;
import org.apache.hadoop.mapreduce.TaskAttemptID;
import org.apache.hadoop.mapreduce.task.TaskAttemptContextImpl;
import org.apache.hadoop.mapreduce.lib.input.FileSplit;

 
public class WikiInputChecks {
    static final String PAGE="<page><title>A</title><ns>0</ns><id>1</id><revision><text>A</text></revision></page>";
    static int count(java.nio.file.Path file, int max) throws Exception {
        Configuration conf=new Configuration();
        conf.setInt("musicbrainz.wiki.max.page.chars",max);
        var context=new TaskAttemptContextImpl(conf,new TaskAttemptID());
        try(var reader=new WikiPageInputFormat.Reader()) {
            reader.initialize(new FileSplit(new Path(file.toUri()),0,Files.size(file),new String[0]),context);
            int n=0;
            while(reader.nextKeyValue()) {
                if(!reader.getCurrentValue().toString().equals(PAGE))throw new AssertionError("Wrong record boundary");
                n++;
            }return n;
        }
    }
    static void bz(OutputStream out,String s) throws IOException {
        var codec=new BZip2Codec();
        codec.setConf(new Configuration());
        var encoded=codec.createOutputStream(out);
        encoded.write(s.getBytes(StandardCharsets.UTF_8));
        encoded.finish();
    }
    public static void main(String[] args) throws Exception {
        java.nio.file.Path dir=Files.createTempDirectory("wiki-input-checks-");
        try {
            var plain=dir.resolve("dump.xml");
            Files.writeString(plain,"<mediawiki>"+PAGE+PAGE+"</mediawiki>");
            if(count(plain,10000)!=2)throw new AssertionError("Plain input count");
            var compressed=dir.resolve("dump.xml.bz2");
            try(var out=Files.newOutputStream(compressed)){bz(out,"<mediawiki>"+PAGE);
            bz(out,PAGE+"</mediawiki>");
            }
            if(count(compressed,10000)!=2)throw new AssertionError("Concatenated bz2 count");
            var broken=dir.resolve("broken.xml");
            Files.writeString(broken,PAGE+"<page>truncated");
            boolean fail=false;
            try{count(broken,10000);
            }catch(EOFException e){fail=true;
            }
            if(!fail)throw new AssertionError("Truncation silently accepted");
            fail=false;
            try{count(plain,16);
            }catch(IOException e){fail=true;
            }
            if(!fail)throw new AssertionError("Page memory bound ignored");
            System.out.println("WikiInputChecks: plain records, concatenated bz2 streams, truncated page and memory bound passed");
        } finally {
            try(var files=Files.list(dir)){for(var f:files.toList())Files.delete(f);
            }Files.delete(dir);
        }
    }
}
