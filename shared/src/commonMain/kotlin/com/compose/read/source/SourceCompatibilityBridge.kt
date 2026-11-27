package com.compose.read.source

/** Legado's portable script API. This stays independent of source names and domains. */
internal val sourceCompatibilityBootstrap = """
function __headers(value){return typeof value==='string'?JSON.parse(value):value||{};}
function __request(url,options){return __response(__call('request',[__call('requestUrl',[String(url),options||{}])]));}
function __response(raw){
  function header(name){var key=Object.keys(raw.headers).filter(function(k){return k.toLowerCase()===String(name).toLowerCase();})[0];return key?raw.headers[key].join(', '):null;}
  var headers=__map({});Object.keys(raw.headers).forEach(function(k){headers.put(k,raw.headers[k].join(', '));});
  headers.get=header;
  headers.values=function(name){var k=Object.keys(raw.headers).filter(function(k){return k.toLowerCase()===String(name).toLowerCase();})[0];return __list(k?raw.headers[k]:[]);};
  var response={body:function(){return raw.body;},bodyAsBytes:function(){return __bytes(__call('base64ToBytes',[raw.bytes]));},
    code:function(){return raw.code;},statusCode:function(){return raw.code;},message:function(){return raw.message;},statusMessage:function(){return raw.message;},
    url:function(){return raw.url;},header:header,hasHeader:function(k){return header(k)!==null;},headers:function(){return headers;},
    isSuccessful:function(){return raw.code>=200 && raw.code<300;},parse:function(){return org.jsoup.Jsoup.parse(raw.body,raw.url);},
    toString:function(){return raw.body;},raw:function(){return response;},request:function(){return {url:function(){return raw.url;}};}};
  return response;
}
java.get=function(url,headers,timeout){if(arguments.length===1)return __call('get',[url]);return __request(url,{headers:__headers(headers),method:'GET',followRedirects:false,timeout:timeout||30000});};
java.head=function(url,headers,timeout){return __request(url,{headers:__headers(headers),method:'HEAD',followRedirects:false,timeout:timeout||30000});};
java.post=function(url,body,headers,timeout){return __request(url,{headers:__headers(headers),method:'POST',body:body,followRedirects:false,timeout:timeout||30000});};
java.connect=function(url,headers,timeout){var o={};if(headers)o.headers=__headers(headers);if(timeout)o.timeout=timeout;return __request(url,o);};
java.ajaxAll=function(urls){return __list(__call('requests',[urls,false,0]).map(__response));};
java.ajaxTestAll=function(urls,timeout){return __list(__call('requests',[urls,true,timeout||30000]).map(__response));};
java.ajax=function(url,timeout){return __request(Array.isArray(url)?url[0]:url,timeout?{timeout:timeout}:{}).body();};
java.getStrResponse=function(){return __request(baseUrl,{});};
java.importScript=function(url){return java.ajax(url);};
java.strToBytes=function(s,charset){return __bytes(__call('textToBytes',[String(s),charset||'UTF-8']));};
java.bytesToStr=function(b,charset){return __call('bytesToText',[b,charset||'UTF-8']);};
String.prototype.getBytes=function(charset){return java.strToBytes(String(this),charset);};
java.base64DecodeToByteArray=function(s){return __bytes(__call('base64ToBytes',[s]));};
java.hexDecodeToByteArray=function(s){return __bytes(__call('hexToBytes',[s]));};
java.digestBase64Str=function(data,algorithm){return __call('bytesToBase64',[java.hexDecodeToByteArray(java.digestHex(data,algorithm))]);};
java.HMacBase64=function(data,algorithm,key){return __call('bytesToBase64',[java.hexDecodeToByteArray(java.HMacHex(data,algorithm,key))]);};
['aes','des'].forEach(function(name){
 java[name+'Base64DecodeToString']=function(data,key,algorithm,iv){return java.createSymmetricCrypto(algorithm,key,iv).decryptStr(data);};
 java[name+'Base64DecodeToByteArray']=function(data,key,algorithm,iv){return java.createSymmetricCrypto(algorithm,key,iv).decrypt(data);};
 java[name+'DecodeToString']=java[name+'Base64DecodeToString'];
 java[name+'EncodeToByteArray']=function(data,key,algorithm,iv){return java.createSymmetricCrypto(algorithm,key,iv).encrypt(data);};
 java[name+'EncodeToBase64String']=function(data,key,algorithm,iv){return java.createSymmetricCrypto(algorithm,key,iv).encryptBase64(data);};
 java[name+'EncodeToString']=function(data,key,algorithm,iv){return java.createSymmetricCrypto(algorithm,key,iv).encrypt(data).toString();};
});
java.aesEncodeToString=java.aesDecodeToString;
java.aesEncodeToBase64ByteArray=function(data,key,algorithm,iv){return java.aesEncodeToBase64String(data,key,algorithm,iv).getBytes();};
java.aesDecodeArgsBase64Str=function(data,key,mode,padding,iv){return java.createSymmetricCrypto('AES/'+mode+'/'+padding,java.base64DecodeToByteArray(key),java.base64DecodeToByteArray(iv)).decryptStr(data);};
java.aesEncodeArgsBase64Str=function(data,key,mode,padding,iv){return java.createSymmetricCrypto('AES/'+mode+'/'+padding,key,iv).encryptBase64(data);};
java.tripleDESDecodeStr=function(data,key,mode,padding,iv){return java.createSymmetricCrypto('DESede/'+mode+'/'+padding,key,iv).decryptStr(data);};
java.tripleDESEncodeBase64Str=function(data,key,mode,padding,iv){return java.createSymmetricCrypto('DESede/'+mode+'/'+padding,key,iv).encryptBase64(data);};
java.tripleDESDecodeArgsBase64Str=function(data,key,mode,padding,iv){return java.createSymmetricCrypto('DESede/'+mode+'/'+padding,java.base64DecodeToByteArray(key),String(iv).getBytes()).decryptStr(data);};
java.tripleDESEncodeArgsBase64Str=function(data,key,mode,padding,iv){return java.createSymmetricCrypto('DESede/'+mode+'/'+padding,java.base64DecodeToByteArray(key),String(iv).getBytes()).encryptBase64(data);};
java.timeFormatUTC=function(value,format,offset){
 var d=new Date(Number(value)+Number(offset||0)*3600000);function pad(n,w){return ('0000'+n).slice(-w);}
 var v={yyyy:pad(d.getUTCFullYear(),4),MM:pad(d.getUTCMonth()+1,2),dd:pad(d.getUTCDate(),2),HH:pad(d.getUTCHours(),2),mm:pad(d.getUTCMinutes(),2),ss:pad(d.getUTCSeconds(),2),SSS:pad(d.getUTCMilliseconds(),3)};
 return String(format||'yyyy-MM-dd HH:mm:ss').replace(/yyyy|SSS|MM|dd|HH|mm|ss/g,function(k){return v[k];});
};
java.htmlFormat=function(s){return __call('htmlFormat',[String(s)]);};
java.t2s=function(s){if(typeof OpenCC==='undefined')(0,eval)(__call('openccLibrary',[]));if(!java.__t2s)java.__t2s=OpenCC.Converter({from:'tw',to:'cn'});return java.__t2s(String(s));};
java.s2t=function(s){if(typeof OpenCC==='undefined')(0,eval)(__call('openccLibrary',[]));if(!java.__s2t)java.__s2t=OpenCC.Converter({from:'cn',to:'tw'});return java.__s2t(String(s));};
['webView','webViewGetSource','webViewGetOverrideUrl'].forEach(function(n){java[n]=function(){return __call(n,Array.prototype.slice.call(arguments));};});
java.webview=java.webView;
cookie.setCookie=function(url,value){return __call('cookieSet',[url,String(value)]);};
cookie.replaceCookie=cookie.setCookie;
cache.delete=function(k){return __call('cacheDelete',[k]);};
function __map(initial){
 var values=Object.assign(Object.create(null),initial||{}), map={};
 map.put=function(k,v){var old=values[k];values[k]=v;return old;};map.get=function(k){return Object.prototype.hasOwnProperty.call(values,k)?values[k]:null;};
 map.containsKey=function(k){return Object.prototype.hasOwnProperty.call(values,k);};map.remove=function(k){var old=values[k];delete values[k];return old;};
 map.size=function(){return Object.keys(values).length;};map.isEmpty=function(){return map.size()===0;};map.clear=function(){values=Object.create(null);};
 map.keySet=function(){return __list(Object.keys(values));};map.values=function(){return __list(Object.keys(values).map(function(k){return values[k];}));};
 map.entrySet=function(){return __list(Object.keys(values).map(function(k){return {getKey:function(){return k;},getValue:function(){return values[k];}};}));};
 map.toJSON=function(){return values;};return map;
}
function __javaString(value,charset){var text=Array.isArray(value)?java.bytesToStr(value,charset):String(value===undefined?'':value);return this instanceof __javaString?new String(text):text;}
__javaString.valueOf=function(value){return String(value);};
Packages.java.lang.String=__javaString;
Packages.java.lang.System={currentTimeMillis:function(){return Date.now();}};
Packages.java.lang.Thread={sleep:function(ms){return __call('sleep',[Number(ms)]);}};
Packages.java.util.UUID={randomUUID:function(){return java.randomUUID();}};
Packages.java.util.HashMap=function(){return __map();};Packages.java.util.LinkedHashMap=Packages.java.util.HashMap;
Packages.java.util.ArrayList=function(values){var a=__list(values?Array.prototype.slice.call(values):[]);a.add=function(v){this.push(v);return true;};a.addAll=function(v){Array.prototype.push.apply(this,v);return true;};a.isEmpty=function(){return this.length===0;};a.clear=function(){this.length=0;};return a;};
Packages.android={text:{TextUtils:{isEmpty:function(v){return v==null||String(v).length===0;}}},util:{Base64:{DEFAULT:0,NO_WRAP:2,URL_SAFE:8,decode:function(v){return java.base64DecodeToByteArray(v);},encodeToString:function(v){return __call('bytesToBase64',[v]);}}}};
java.lang=Packages.java.lang;java.util=Packages.java.util;
if(!String.prototype.equals)String.prototype.equals=function(other){return String(this)===String(other);};
if(!String.prototype.contains)String.prototype.contains=function(part){return String(this).indexOf(part)>=0;};
if(!String.prototype.replaceAll)String.prototype.replaceAll=function(pattern,replacement){return String(this).replace(new RegExp(pattern,'g'),replacement);};
org.jsoup.Jsoup.connect=function(url){
 var options={headers:{},method:'GET',followRedirects:true}, connection={};
 ['timeout','followRedirects','method'].forEach(function(k){connection[k]=function(v){options[k]=v;return connection;};});
 connection.header=function(k,v){options.headers[k]=v;return connection;};connection.headers=function(v){Object.assign(options.headers,__headers(v));return connection;};
 connection.userAgent=function(v){return connection.header('User-Agent',v);};connection.referrer=function(v){return connection.header('Referer',v);};
 connection.requestBody=function(v){options.body=v;return connection;};connection.ignoreContentType=connection.ignoreHttpErrors=function(){return connection;};
 connection.execute=function(){return __request(url,options);};connection.get=function(){options.method='GET';return connection.execute().parse();};connection.post=function(){options.method='POST';return connection.execute().parse();};return connection;
};
org.jsoup.Connection={Method:{GET:'GET',POST:'POST',HEAD:'HEAD',PUT:'PUT',PATCH:'PATCH',DELETE:'DELETE',OPTIONS:'OPTIONS'}};Packages.org=org;
Packages.cn={hutool:{core:{codec:{Base64:{decode:java.base64DecodeToByteArray,decodeStr:java.base64Decode,encode:java.base64Encode}},util:{HexUtil:{decodeHex:java.hexDecodeToByteArray,encodeHexStr:java.hexEncodeToString},StrUtil:{isBlank:function(v){return v==null||String(v).trim()==='';},isNotBlank:function(v){return v!=null&&String(v).trim()!=='';}}}},crypto:{digest:{DigestUtil:{md5Hex:java.md5Encode,sha256Hex:function(s){return java.digestHex(s,'SHA-256');}}}}}};
function importClass(type){if(type===Packages.java.lang.String)return;Object.keys(Packages.java.util).forEach(function(k){if(Packages.java.util[k]===type)globalThis[k]=type;});}
function importPackage(value){Object.keys(value).forEach(function(k){globalThis[k]=value[k];});}
""".trimIndent()
