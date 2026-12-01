import java.io.*;
import java.nio.charset.StandardCharsets;
import org.apache.hadoop.io.*;
import org.apache.hadoop.io.compress.CompressionCodecFactory;
import org.apache.hadoop.mapreduce.*;
import org.apache.hadoop.mapreduce.lib.input.*;

 
public class WikiPageInputFormat extends FileInputFormat<LongWritable,Text> {
    @Override protected boolean isSplitable(JobContext c, org.apache.hadoop.fs.Path p) { return false;
    }
    @Override public RecordReader<LongWritable,Text> createRecordReader(InputSplit s, TaskAttemptContext c) {
        return new Reader();
    }
    public static class Reader extends RecordReader<LongWritable,Text> {
        private java.io.Reader input;
        private final LongWritable key=new LongWritable();
        private final Text value=new Text();
        private long count;
        private int max;
        private boolean done;
        @Override public void initialize(InputSplit split, TaskAttemptContext context) throws IOException {
            FileSplit file=(FileSplit)split;
            InputStream raw=file.getPath().getFileSystem(context.getConfiguration()).open(file.getPath());
            try {
                var codec=new CompressionCodecFactory(context.getConfiguration()).getCodec(file.getPath());
                input=new BufferedReader(new InputStreamReader(codec==null?raw:codec.createInputStream(raw),StandardCharsets.UTF_8),65536);
            } catch(IOException|RuntimeException e) {raw.close();
            throw e;
            }
            max=context.getConfiguration().getInt("musicbrainz.wiki.max.page.chars",32*1024*1024);
        }
        @Override public boolean nextKeyValue() throws IOException {
            String start="<page>", end="</page>";
            int matched=0,ch;
            while((ch=input.read())!=-1) {
                if(ch==start.charAt(matched)) matched++;
                else matched=ch=='<'?1:0;
                if(matched==start.length()) break;
            }
            if(ch==-1) {done=true;
            return false;
            }
            StringBuilder page=new StringBuilder(start);
            matched=0;
            while((ch=input.read())!=-1) {
                page.append((char)ch);
                if(page.length()>max) throw new IOException("Wiki page exceeds configured char limit");
                if(ch==end.charAt(matched)) matched++;
                else matched=ch=='<'?1:0;
                if(matched==end.length()) { key.set(++count);
                value.set(page.toString());
                return true;
                }
            }
            throw new EOFException("Truncated wiki <page> in dump");
        }
        @Override public LongWritable getCurrentKey(){return key;
        }
        @Override public Text getCurrentValue(){return value;
        }
        @Override public float getProgress(){return done?1:0;
        }
        @Override public void close() throws IOException {if(input!=null)input.close();
        }
    }
}
