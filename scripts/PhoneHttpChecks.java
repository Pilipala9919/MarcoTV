// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class PhoneHttpChecks {
    static int passed;
    static void check(String name,boolean ok){if(!ok)throw new AssertionError(name);passed++;System.out.println("PASS "+name);}
    static PhoneHttp.Request parse(String input)throws Exception{return PhoneHttp.readHead(new ByteArrayInputStream(input.getBytes(StandardCharsets.US_ASCII)));}
    static void reject(String name,String input)throws Exception{boolean rejected=false;try{parse(input);}catch(Exception e){rejected=true;}check(name,rejected);}
    static String send(int port,String input)throws Exception{try(Socket s=new Socket("127.0.0.1",port)){s.setSoTimeout(3000);s.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[1024];int n;while((n=s.getInputStream().read(b))!=-1)out.write(b,0,n);return out.toString("UTF-8");}}
    public static void main(String[] args)throws Exception{
        check("valid_query_decode",parse("GET /art?id=a%2Fb HTTP/1.1\r\nHost: localhost\r\n\r\n").param("id").equals("a/b"));
        reject("duplicate_length","POST /action HTTP/1.1\r\nHost: localhost\r\nContent-Length: 0\r\nContent-Length: 1\r\n\r\n");
        reject("chunked_framing","POST /action HTTP/1.1\r\nHost: localhost\r\nContent-Length: 0\r\nTransfer-Encoding: chunked\r\n\r\n");
        reject("missing_length","POST /action HTTP/1.1\r\nHost: localhost\r\n\r\n");
        reject("negative_length","POST /action HTTP/1.1\r\nHost: localhost\r\nContent-Length: -1\r\n\r\n");
        reject("get_body","GET / HTTP/1.1\r\nHost: localhost\r\nContent-Length: 2\r\n\r\n");
        reject("absolute_target","GET http://example.com/ HTTP/1.1\r\nHost: localhost\r\n\r\n");
        reject("folded_header","GET / HTTP/1.1\r\nHost: localhost\r\n Folded: value\r\n\r\n");
        reject("header_limit","GET / HTTP/1.1\r\nHost: localhost\r\nLarge: "+new String(new char[9000]).replace('\0','x')+"\r\n\r\n");
        File folder=Files.createTempDirectory("marcotv-http-test").toFile();
        File stale=new File(folder,"phone-leftover.part");
        stale.createNewFile();
        boolean deadlineRejected=false;
        try{
            PhoneHttp.readHead(new ByteArrayInputStream("GET / HTTP/1.1\r\nHost: a\r\n\r\n".getBytes(StandardCharsets.US_ASCII)),System.currentTimeMillis()-1);
        }catch(SocketTimeoutException expected){
            deadlineRejected=true;
        }
        check("header_deadline_enforced",deadlineRejected);
        File inbox=Files.createTempDirectory("received-files").toFile();
        PhoneHttp server=new PhoneHttp(InetAddress.getByName("127.0.0.1"),0,folder,new PhoneHttp.Handler(){
            public PhoneHttp.Response check(PhoneHttp.Request r){return r.path.equals("/denied")?PhoneHttp.Response.text(401,"denied"):null;}
            public PhoneHttp.Response handle(PhoneHttp.Request r)throws Exception{
                if(r.path.equals("/receive-file")){
                    File saved=PhoneInbox.save(inbox,r.header("x-marco-file-name"),r.body);
                    return PhoneHttp.Response.text(200,saved.getName());
                }
                if(r.path.equals("/cast"))return PhoneHttp.Response.text(200,"cast:"+(r.body==null?0:r.body.length()));
                if(r.path.equals("/upload"))return PhoneHttp.Response.text(200,"upload:"+(r.body==null?0:r.body.length()));
                if(r.path.equals("/upload-cover"))return PhoneHttp.Response.text(200,"upload-cover:"+(r.body==null?0:r.body.length()));
                if(r.path.equals("/upload-video"))return PhoneHttp.Response.text(200,"upload-video:"+(r.body==null?0:r.body.length()));
                return PhoneHttp.Response.text(200,r.remoteAddress+":"+r.text());
            }
        });int port=server.port();
        try{
            check("stale_part_files_cleaned_on_start",!stale.exists());
            String response=send(port,"POST /action HTTP/1.1\r\nHost: localhost\r\nContent-Length: 5\r\n\r\nhello");
            check("body_roundtrip",response.endsWith("127.0.0.1:hello")&&response.startsWith("HTTP/1.1 200"));
            try(Socket slow1=new Socket("127.0.0.1",port);Socket slow2=new Socket("127.0.0.1",port)){
                slow1.getOutputStream().write("GET /".getBytes(StandardCharsets.US_ASCII));
                slow2.getOutputStream().write("GET /".getBytes(StandardCharsets.US_ASCII));
                String concurrent=send(port,"POST /action HTTP/1.1\r\nHost: localhost\r\nContent-Length: 2\r\n\r\nok");
                check("slow_headers_do_not_starve_requests",concurrent.endsWith("127.0.0.1:ok")&&concurrent.startsWith("HTTP/1.1 200"));
            }
            check("response_is_not_cached",response.contains("Cache-Control: no-store")&&response.contains("X-Frame-Options: DENY"));
            check("oversized_body_rejected_before_upload",send(port,"POST /action HTTP/1.1\r\nHost: localhost\r\nContent-Length: 70000\r\n\r\n").startsWith("HTTP/1.1 413"));
            String largePayload=new String(new char[70000]).replace('\0','a');
            check("authorized_cast_endpoint_accepts_extended_body_limit",send(port,"POST /cast HTTP/1.1\r\nHost: localhost\r\nContent-Length: 70000\r\n\r\n"+largePayload).endsWith("cast:70000"));
            check("upload_limit_relaxed_to_50mb",PhoneHttp.MAX_UPLOAD_BYTES==50L*1024*1024);
            check("authorized_upload_accepts_body",send(port,"POST /upload HTTP/1.1\r\nHost: localhost\r\nContent-Length: 70000\r\n\r\n"+largePayload).endsWith("upload:70000"));
            check("upload_over_50mb_rejected_413",send(port,"POST /upload HTTP/1.1\r\nHost: localhost\r\nContent-Length: "+(PhoneHttp.MAX_UPLOAD_BYTES+1)+"\r\n\r\n").startsWith("HTTP/1.1 413"));
            check("authorized_cover_upload_accepts_body",send(port,"POST /upload-cover HTTP/1.1\r\nHost: localhost\r\nContent-Length: 70000\r\n\r\n"+largePayload).endsWith("upload-cover:70000"));
            check("cover_upload_over_50mb_rejected_413",send(port,"POST /upload-cover HTTP/1.1\r\nHost: localhost\r\nContent-Length: "+(PhoneHttp.MAX_UPLOAD_BYTES+1)+"\r\n\r\n").startsWith("HTTP/1.1 413"));
            check("video_upload_limit_is_80mb",PhoneHttp.MAX_VIDEO_UPLOAD_BYTES==80L*1024*1024);
            check("authorized_video_upload_accepts_body",send(port,"POST /upload-video HTTP/1.1\r\nHost: localhost\r\nContent-Length: 70000\r\n\r\n"+largePayload).endsWith("upload-video:70000"));
            check("video_upload_over_80mb_rejected_413",send(port,"POST /upload-video HTTP/1.1\r\nHost: localhost\r\nContent-Length: "+(PhoneHttp.MAX_VIDEO_UPLOAD_BYTES+1)+"\r\n\r\n").startsWith("HTTP/1.1 413"));
            check("csp_allows_blob_video_preview",response.contains("media-src 'self' blob:"));
            check("authorization_precedes_upload",send(port,"POST /denied HTTP/1.1\r\nHost: localhost\r\nContent-Length: 70000\r\n\r\n").startsWith("HTTP/1.1 401"));
            String filePost="POST /receive-file HTTP/1.1\r\nHost: localhost\r\nX-Marco-File-Name: ";
            for(String name:new String[]{"tv.apk","archive.zip","notes.txt","empty.bin"}){
                String payload=name.equals("empty.bin")?"":largePayload;
                String head=filePost+name+"\r\nContent-Length: "+payload.length()+"\r\n\r\n";
                check("save_"+name,send(port,head+payload).endsWith(name)
                        && java.util.Arrays.equals(Files.readAllBytes(new File(inbox,name).toPath()),payload.getBytes(StandardCharsets.US_ASCII)));
            }
            check("duplicate_file_preserves_original",send(port,filePost+"tv.apk\r\nContent-Length: 1\r\n\r\nb").endsWith("tv (2).apk")
                    &&new File(inbox,"tv.apk").length()==largePayload.length());
            check("over_file_limit",send(port,filePost+"big.zip\r\nContent-Length: 268435457\r\n\r\n").startsWith("HTTP/1.1 413"));
            check("file_name_validation",!PhoneInbox.validName("../foo")&&!PhoneInbox.validName("a\\b")&&!PhoneInbox.validName(".")&&PhoneInbox.validName("中文 文件.zip"));
            for(File f:inbox.listFiles())f.delete();
            inbox.delete();
            check("temporary_bodies_removed",folder.list().length==0);
        }finally{server.close();folder.delete();}
        boolean stopped=false;try{new Socket("127.0.0.1",port).close();}catch(IOException e){stopped=true;}check("server_stops_listening",stopped);
        System.out.println("OK "+passed+" phone transport checks");
    }
}
