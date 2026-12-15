// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Bounded, session-only HTTP transport. No arbitrary file or shell routes. */
final class PhoneHttp implements AutoCloseable {
    interface Handler {
        Response check(Request r) throws Exception;
        Response handle(Request r) throws Exception;
    }
    static final class Request {
        String method, path, target, remoteAddress="";
        long length;
        final Map<String,String> headers=new HashMap<>();
        File body;
        String header(String name){
            String value=headers.get(name);
            return value==null?"":value;
        }
        String text() throws IOException {
            if(length>65536)throw new IOException("body limit");
            if(body==null)return "";
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=new FileInputStream(body)){
                copy(in,out);
            }
            return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }
        String param(String key) throws IOException {
            int q=target.indexOf('?');
            if(q<0)return "";
            for(String part:target.substring(q+1).split("&")){
                String[] pair=part.split("=",2);
                if(URLDecoder.decode(pair[0],"UTF-8").equals(key))return pair.length<2?"":URLDecoder.decode(pair[1],"UTF-8");
            }
            return "";
        }
    }
    static final class Response {
        int code;
        String type;
        byte[] bytes;
        File file;
        boolean deleteFile;
        final Map<String,String> headers=new LinkedHashMap<>();
        Response(int c,String t,byte[] b){
            code=c;
            type=t;
            bytes=b;
        }
        static Response text(int c,String s){
            return new Response(c,"text/plain; charset=utf-8",s.getBytes(StandardCharsets.UTF_8));
        }
        static Response file(File f,String type,boolean delete){
            Response r=new Response(200,type,null);
            r.file=f;
            r.deleteFile=delete;
            return r;
        }
    }
    static int headerTimeoutMs=5000;
    static final int MAX_PER_IP=8;
    static final long MAX_UPLOAD_BYTES=50L*1024*1024;
    static final long MAX_VIDEO_UPLOAD_BYTES=80L*1024*1024;
    static final long MAX_FILE_BYTES = 256L * 1024 * 1024;
    static final int FILE_TIMEOUT_MS = 10 * 60 * 1000;
    private final java.util.concurrent.Semaphore fileUpload = new java.util.concurrent.Semaphore(1);
    volatile int receivePercent=-1;
    private volatile long lastFileFailure;
    boolean recentFileFailure(){
        long failure=lastFileFailure;
        return failure!=0 && System.nanoTime()-failure<5_000_000_000L;
    }
    private final ServerSocket server;
    private final File folder;
    private final Handler handler;
    private final ThreadPoolExecutor pool=new ThreadPoolExecutor(4,8,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(24));
    private final Set<Socket> sockets=Collections.synchronizedSet(new HashSet<>());
    private final Map<String,Integer> activeByIp=new HashMap<>();
    private volatile boolean closed;
    PhoneHttp(InetAddress address,int port,File folder,Handler handler)throws IOException{
        this.folder=folder;
        this.handler=handler;
        folder.mkdirs();
        File[] stale=folder.listFiles(f->f.isFile()&&f.getName().startsWith("phone-")&&f.getName().endsWith(".part"));
        if(stale!=null)for(File f:stale)f.delete();
        server=new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(address,port),8);
        Thread accept=new Thread(()->{
            while(!closed)try{
                Socket s=server.accept();
                String ip=s.getInetAddress()==null?"":s.getInetAddress().getHostAddress();
                if(!acquireIp(ip)){
                    try{
                        s.close();
                    }catch(IOException ignored){}
                    continue;
                }
                try{
                    s.setSoTimeout(Math.max(200,Math.min(4000,headerTimeoutMs)));
                    sockets.add(s);
                    pool.execute(()->serve(s,ip));
                }catch(RejectedExecutionException|IOException full){
                    sockets.remove(s);
                    releaseIp(ip);
                    try{
                        s.close();
                    }catch(IOException ignored){}
                }
            }catch(IOException ignored){
                if(!closed&&server.isClosed())close();
            }
        },"MarcoPhoneAccept");
        accept.setDaemon(true);
        accept.start();
    }
    private boolean acquireIp(String ip){
        if(ip.isEmpty())return true;
        synchronized(activeByIp){
            Integer count=activeByIp.get(ip);
            int current=count==null?0:count;
            if(current>=MAX_PER_IP)return false;
            activeByIp.put(ip,current+1);
            return true;
        }
    }
    private void releaseIp(String ip){
        if(ip.isEmpty())return;
        synchronized(activeByIp){
            Integer count=activeByIp.get(ip);
            int current=count==null?0:count;
            if(current<=1)activeByIp.remove(ip);
            else activeByIp.put(ip,current-1);
        }
    }
    int port(){
        return server.getLocalPort();
    }
    private void serve(Socket socket,String ip){
        Request request=null;
        Response result=null;
        boolean trackingUpload=false;
        boolean receivingFile=false;
        try(Socket s=socket){
            InputStream in=new BufferedInputStream(s.getInputStream());
            try{
                request=readHead(in,System.currentTimeMillis()+headerTimeoutMs);
                request.remoteAddress=ip;
                result=handler.check(request);
                if(result==null){
                    s.setSoTimeout(12000);
                    boolean isUpload=request.path.equals("/upload")||request.path.equals("/upload-cover")
                            ||request.path.equals("/upload-video")||request.path.equals("/restore")
                            ||request.path.equals("/cast");
                    long max=(request.path.equals("/restore")||request.path.equals("/cast"))?128L*1024*1024
                            :request.path.equals("/upload-video")?MAX_VIDEO_UPLOAD_BYTES
                            :(request.path.equals("/upload")||request.path.equals("/upload-cover"))?MAX_UPLOAD_BYTES:65536;
                    boolean inbox=request.path.equals("/receive-file");
                    if(inbox)max=MAX_FILE_BYTES;
                    if(request.length>max)result=Response.text(413,"文件过大");
                    else if(inbox && folder.getUsableSpace()<request.length+16L*1024*1024)result=Response.text(507,"电视存储空间不足");
                    else if(inbox && !(receivingFile=fileUpload.tryAcquire()))result=Response.text(409,"正在接收其他文件");
                    else{
                        if(inbox || (isUpload && request.length>0)){
                            trackingUpload=true;
                            receivePercent=0;
                            lastFileFailure=0;
                        }
                        if(request.length>0 || inbox){
                            if(folder.getUsableSpace()<request.length+16L*1024*1024)throw new IOException("space");
                            request.body=File.createTempFile("phone-",".part",folder);
                            long end=System.currentTimeMillis()+(inbox?FILE_TIMEOUT_MS:120000),remaining=request.length;
                            try(OutputStream out=new FileOutputStream(request.body)){
                                byte[] block=new byte[16384];
                                while(remaining>0){
                                    if(closed||System.currentTimeMillis()>end)throw new IOException("deadline");
                                    int n=in.read(block,0,(int)Math.min(block.length,remaining));
                                    if(n<0)throw new EOFException();
                                    out.write(block,0,n);
                                    remaining-=n;
                                    if(trackingUpload && request.length>0)receivePercent=(int)(100L*(request.length-remaining)/request.length);
                                }
                            }
                        }
                        result=handler.handle(request);
                    }
                }
            }catch(Exception error){
                result=Response.text(400,"请求未完成，请刷新后重试");
            }
            if(result==null)result=Response.text(500,"暂时无法完成");
            OutputStream out=new BufferedOutputStream(s.getOutputStream());
            long size=result.file==null?result.bytes.length:result.file.length();
            StringBuilder h=new StringBuilder("HTTP/1.1 "+result.code+" "+(result.code==200?"OK":"Error")+"\r\nContent-Type: "+result.type+"\r\nContent-Length: "+size+"\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n");
            h.append("Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' blob: data:; media-src 'self' blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'\r\n");
            for(Map.Entry<String,String> e:result.headers.entrySet())h.append(e.getKey()).append(": ")
                    .append(e.getValue()).append("\r\n");
            h.append("\r\n");
            out.write(h.toString().getBytes(StandardCharsets.US_ASCII));
            if(result.file==null)out.write(result.bytes);
            else try(InputStream data=new FileInputStream(result.file)){
                copy(data,out);
            }
            out.flush();
        }catch(IOException ignored){}finally{
            if(trackingUpload || receivingFile){
                if(result==null||result.code>=400)lastFileFailure=System.nanoTime();
                receivePercent=-1;
            }
            if(receivingFile){
                fileUpload.release();
            }
            sockets.remove(socket);
            releaseIp(ip);
            if(request!=null&&request.body!=null)request.body.delete();
            if(result!=null&&result.deleteFile&&result.file!=null)result.file.delete();
        }
    }
    static Request readHead(InputStream in)throws IOException{
        return readHead(in,System.currentTimeMillis()+headerTimeoutMs);
    }
    static Request readHead(InputStream in,long deadline)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        int state=0;
        while(state<4){
            if(System.currentTimeMillis()>deadline)throw new SocketTimeoutException("header deadline");
            int c=in.read();
            if(c<0)throw new EOFException();
            if(b.size()>=8192)throw new IOException("header limit");
            b.write(c);
            state=(state==0&&c==13)?1:(state==1&&c==10)?2:(state==2&&c==13)?3:(state==3&&c==10)?4:c==13?1:0;
        }
        String[] lines=new String(b.toByteArray(),StandardCharsets.US_ASCII).split("\r\n");
        String[] first=lines[0].split(" ");
        if(first.length!=3||!first[2].equals("HTTP/1.1")||!Arrays.asList("GET","POST").contains(first[0])||!first[1].startsWith("/")||first[1].startsWith("//")||first[1].contains("#"))throw new IOException("request line");
        Request r=new Request();
        r.method=first[0];
        r.target=first[1];
        r.path=first[1].split("\\?",2)[0];
        for(int i=1;i<lines.length;i++){
            int colon=lines[i].indexOf(':');
            if(colon<1||Character.isWhitespace(lines[i].charAt(0)))throw new IOException("header");
            String key=lines[i].substring(0,colon).toLowerCase(Locale.ROOT);
            if(r.headers.put(key,lines[i].substring(colon+1).trim())!=null)throw new IOException("duplicate header");
        }
        if(r.header("host").isEmpty()||!r.header("transfer-encoding").isEmpty()||!r.header("expect").isEmpty())throw new IOException("framing");
        String length=r.header("content-length");
        if(r.method.equals("POST")&&!length.matches("[0-9]{1,9}"))throw new IOException("length required");
        r.length=length.isEmpty()?0:Long.parseLong(length);
        if(r.length<0||(r.method.equals("GET")&&r.length!=0))throw new IOException("length");
        return r;
    }
    private static void copy(InputStream in,OutputStream out)throws IOException{
        byte[] b=new byte[16384];
        int n;
        while((n=in.read(b))!=-1)out.write(b,0,n);
    }
    public void close(){
        if(closed)return;
        closed=true;
        try{
            server.close();
        }catch(IOException ignored){}
        synchronized(sockets){
            for(Socket s:sockets)try{
                s.close();
            }catch(IOException ignored){}
            sockets.clear();
        }
        pool.shutdownNow();
    }
}
