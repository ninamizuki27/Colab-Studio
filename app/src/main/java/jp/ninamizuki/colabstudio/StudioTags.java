package jp.ninamizuki.colabstudio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;

/** Tag names and translations only. No images or generation requests are downloaded. */
final class StudioTags {
    static final String SOURCE="https://github.com/PYU224/tagdb-updater";
    private static final String CSV="https://raw.githubusercontent.com/PYU224/tagdb-updater/main/dist/danbooru-ja.csv";
    static final class Tag {
        final String name,ja,aliases,key,jkey,akey;
        final int category;
        final long posts;
        Tag(String n,String j,String a,int c,long p) {
            name=n;ja=j;aliases=a;category=c;posts=p;
            key=normalize(n);jkey=normalize(j);akey=normalize(a);
        }
    }
    private final Map<String,String> basic;
    private volatile List<Tag> data=Collections.emptyList();
    private volatile Map<String,Tag> exact=Collections.emptyMap();
    StudioTags(Map<String,String> basic){this.basic=new LinkedHashMap<>(basic);}
    static String normalize(String s){
        String v=Normalizer.normalize(s==null?"":s,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replace('_',' ');
        StringBuilder out=new StringBuilder(v.length());
        for(int i=0;i<v.length();i++){char ch=v.charAt(i);out.append(ch>=0x30a1&&ch<=0x30f6?(char)(ch-0x60):ch);}
        return out.toString().trim().replaceAll("\\s+"," ");
    }
    static boolean japanese(String s){return s!=null&&s.matches("(?s).*[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}].*");}
    int size(){return data.size();}
    String japaneseLabel(String tag){String n=normalize(tag);Tag t=exact.get(n);if(t!=null&&!t.ja.isEmpty())return t.ja;String b=basic.get(n);return b==null?"":b;}
    private static List<String> csv(String line){
        ArrayList<String> fields=new ArrayList<>();StringBuilder b=new StringBuilder();boolean quoted=false;
        for(int i=0;i<line.length();i++){char c=line.charAt(i);
            if(c=='"'){if(quoted&&i+1<line.length()&&line.charAt(i+1)=='"'){b.append('"');i++;}else quoted=!quoted;}
            else if(c==','&&!quoted){fields.add(b.toString());b.setLength(0);}else b.append(c);
        }fields.add(b.toString());return fields;
    }
    private void parse(File file)throws IOException{
        ArrayList<Tag> rows=new ArrayList<>();HashMap<String,Tag> map=new HashMap<>();
        try(BufferedReader r=new BufferedReader(new InputStreamReader(new FileInputStream(file),StandardCharsets.UTF_8),65536)){
            String line;while((line=r.readLine())!=null){if(line.length()>16384)continue;List<String> f=csv(line);if(f.size()<5)continue;
                try{String name=f.get(0).replace("\ufeff","").trim().replace('_',' ');int category=Integer.parseInt(f.get(1));long count=Long.parseLong(f.get(2));
                    if(name.isEmpty()||name.length()>240||count<0||!(category==0||category==1||category==3||category==4||category==5))continue;
                    String ja=f.get(4).trim();String manual=basic.get(name);if(manual!=null&&!manual.isEmpty()&&!ja.contains(manual))ja=ja.isEmpty()?manual:manual+" / "+ja;
                    Tag t=new Tag(name,ja,f.get(3),category,count);
                    if(!map.containsKey(t.key)){map.put(t.key,t);rows.add(t);}if(rows.size()>=250000)break;
                }catch(NumberFormatException ignored){}
            }
        }
        if(rows.size()<1000)throw new IOException("辞書の形式が変わったか、取得内容が不完全です");
        for(Map.Entry<String,String> b:basic.entrySet())if(!map.containsKey(normalize(b.getKey()))){Tag t=new Tag(b.getKey(),b.getValue(),"",0,0);map.put(t.key,t);rows.add(t);}
        rows.sort((a,b)->Long.compare(b.posts,a.posts));exact=Collections.unmodifiableMap(map);data=Collections.unmodifiableList(rows);
    }
    void load(File directory,OkHttpClient http,boolean refresh)throws IOException{
        File saved=new File(directory,"studio-tags-ja-v1.csv"),tmp=new File(directory,"studio-tags-ja-v1.part");
        if(saved.isFile()&&!refresh){try{parse(saved);return;}catch(IOException ignored){}}
        OkHttpClient client=http.newBuilder().readTimeout(40,TimeUnit.SECONDS).callTimeout(180,TimeUnit.SECONDS).build();
        try(Response response=client.newCall(new Request.Builder().url(CSV).build()).execute()){
            if(!response.isSuccessful()||response.body()==null)throw new IOException("辞書 HTTP "+response.code());
            long total=0;try(InputStream in=response.body().byteStream();OutputStream out=new FileOutputStream(tmp)){byte[] buffer=new byte[65536];int n;while((n=in.read(buffer))!=-1){total+=n;if(total>64L*1024*1024)throw new IOException("辞書が大きすぎます");out.write(buffer,0,n);}}
            parse(tmp);if(!tmp.renameTo(saved))throw new IOException("辞書を端末に保存できません");
        }finally{tmp.delete();}
    }
    private static int score(Tag t,String q,String[] terms){
        if(q.isEmpty())return 1;
        if(t.key.equals(q)||t.jkey.equals(q))return 600;
        if(t.key.startsWith(q)||t.jkey.startsWith(q))return 420;
        if(t.key.contains(q)||t.jkey.contains(q))return 310;
        if(t.akey.equals(q)||t.akey.startsWith(q))return 280;
        if(t.akey.contains(q))return 210;
        if(terms.length>1){for(String term:terms)if(!t.key.contains(term)&&!t.jkey.contains(term)&&!t.akey.contains(term))return 0;return 150;}
        return 0;
    }
    static final class Hit{final Tag tag;final int score;Hit(Tag t,int s){tag=t;score=s;}}
    List<Tag> search(String query,int category,int limit){
        String q=normalize(query);String[] terms=q.split(" ");List<Tag> source=data;
        if(source.isEmpty()){ArrayList<Tag> fallback=new ArrayList<>();for(Map.Entry<String,String> e:basic.entrySet())fallback.add(new Tag(e.getKey(),e.getValue(),"",0,0));source=fallback;}
        Comparator<Hit> quality=Comparator.comparingInt((Hit h)->h.score).thenComparingLong(h->h.tag.posts);
        PriorityQueue<Hit> best=new PriorityQueue<>(limit+1,quality);
        for(Tag t:source){if(category>=0&&t.category!=category)continue;if(q.isEmpty()&&category<0&&t.category!=0)continue;int s=score(t,q,terms);if(s==0)continue;
            if(best.size()<limit)best.add(new Hit(t,s));else{Hit first=best.peek();if(s>first.score||s==first.score&&t.posts>first.tag.posts){best.poll();best.add(new Hit(t,s));}}
            if(q.isEmpty()&&best.size()>=limit)break;
        }
        ArrayList<Hit> sorted=new ArrayList<>(best);sorted.sort(quality.reversed());ArrayList<Tag> result=new ArrayList<>();for(Hit h:sorted)result.add(h.tag);return result;
    }
}
