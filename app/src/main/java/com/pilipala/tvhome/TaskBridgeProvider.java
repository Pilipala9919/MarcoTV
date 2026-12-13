// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;

/** Shell-only Binder handoff. No files, task data, or commands are exposed by this provider. */
public final class TaskBridgeProvider extends ContentProvider {
    private Binder createLifetimeBinder(final IBinder peer){
        return new Binder(){
            @Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags)throws RemoteException{
                if(code==TaskBridgeServer.EVENT_VOLUME_STATE){
                    if(Binder.getCallingUid()!=2000)throw new SecurityException("shell setup only");
                    data.enforceInterface(TaskBridgeServer.DESCRIPTOR);
                    String json=data.readString();
                    if(json!=null&&json.length()<=8192){
                        try{
                            TaskBridgeClient.onServerStateChanged(getContext(),peer,new org.json.JSONObject(json));
                        }catch(Exception ignored){}
                    }
                    return true;
                }
                if(code==TaskBridgeServer.EVENT_HOME_TRIGGER){
                    if(Binder.getCallingUid()!=2000)throw new SecurityException("shell setup only");
                    data.enforceInterface(TaskBridgeServer.DESCRIPTOR);
                    String json=data.readString();
                    if(json!=null&&json.length()<=2048){
                        try{
                            TaskBridgeClient.onBridgeHomeTrigger(getContext(),peer,new org.json.JSONObject(json));
                        }catch(Exception ignored){}
                    }
                    return true;
                }
                return super.onTransact(code,data,reply,flags);
            }
        };
    }
    @Override public boolean onCreate(){
        return true;
    }
    @Override public Bundle call(String method,String arg,Bundle extras){
        if(Binder.getCallingUid()!=2000||!"connect".equals(method)||extras==null)throw new SecurityException("shell setup only");
        IBinder service=extras.getBinder("service");
        if(service==null)throw new IllegalArgumentException("missing service");
        TaskBridgeClient.attach(getContext(),service);
        TaskBridgeClient.sync(getContext());
        Bundle reply=new Bundle();
        reply.putBinder("lifetime",createLifetimeBinder(service));
        return reply;
    }
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String sort){
        throw new UnsupportedOperationException();
    }
    @Override public String getType(Uri uri){
        return null;
    }
    @Override public Uri insert(Uri u,ContentValues v){
        throw new UnsupportedOperationException();
    }
    @Override public int delete(Uri u,String s,String[] a){
        throw new UnsupportedOperationException();
    }
    @Override public int update(Uri u,ContentValues v,String s,String[] a){
        throw new UnsupportedOperationException();
    }
}
