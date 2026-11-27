package com.compose.read.source

internal val sourceBridgeBootstrap = """
var result, baseUrl, key, page, book, chapter, source;
function __call(name,args) { return __hydrate(JSON.parse(__native(name, JSON.stringify(args)))); }
function __list(a) {
  a.size=function(){return this.length;}; a.get=function(i){return this[i];};
  a.first=function(){return this[0] || null;}; a.last=function(){return this[this.length-1] || null;};
  a.toArray=function(){return this;};
  a.text=function(){return this.map(function(x){return x.text();}).join(' ');};
  a.html=function(){return this.map(function(x){return x.html();}).join('\n');};
  a.attr=function(k){return this.length ? this[0].attr(k) : '';};
  a.select=function(q){var a=[];this.forEach(function(x){a=a.concat(x.select(q));});return __list(a);};
  return a;
}
function __hydrate(x) {
  if (Array.isArray(x)) return __list(x.map(__hydrate));
  if (x && typeof x === 'object' && x.__node) {
    ['text','ownText','html','outerHtml','attr','absUrl','hasAttr','removeAttr','select','selectFirst','children','child','parent','parents','nextElementSibling','previousElementSibling','siblingElements','remove','clone','tagName','id','className','hasClass','addClass','removeClass','append','prepend','before','after','empty','textNodes','getElementsByTag','getElementsByClass','getElementById','toString'].forEach(function(n){
      x[n]=function(){return __call('node',[x.__node,n].concat(Array.prototype.slice.call(arguments)));};
    });
    x.toJSON=function(){return {__node:x.__node};};
  }
  if(x && typeof x==='object' && x.__text!==undefined){x.text=x.toString=function(){return x.__text;};}
  return x;
}
function __run(code, bindings) {
  var old=[result,baseUrl,key,page,book,chapter];
  result=__hydrate(bindings.result);baseUrl=bindings.baseUrl;key=bindings.key;page=bindings.page;
  book=bindings.book;chapter=bindings.chapter;
  book.getVariable=function(){return JSON.stringify(book.variable || {});};
  book.getBookUrl=function(){return book.bookUrl || '';};
  ['name','author','bookUrl','tocUrl','origin','variable'].forEach(function(k){
    var suffix=k.charAt(0).toUpperCase()+k.slice(1);book['get'+suffix]=function(){return book[k];};book['set'+suffix]=function(v){book[k]=v;};
  });
  var chapterFlags={};
  ['isVip','isPay','isVolume'].forEach(function(k){
    chapterFlags[k]=chapter[k]===true;
    chapter[k]=function(){return chapterFlags[k];};
    chapter['set'+k.charAt(0).toUpperCase()+k.slice(1)]=function(v){chapterFlags[k]=!!v;};
  });
  ['title','url','index','baseUrl','bookUrl','tag','wordCount'].forEach(function(k){
    var suffix=k.charAt(0).toUpperCase()+k.slice(1);chapter['get'+suffix]=function(){return chapter[k];};chapter['set'+suffix]=function(v){chapter[k]=v;};
  });
  chapter.getAbsoluteURL=function(){return chapter.url;};
  chapter.getVariable=function(k){return arguments.length?java.get(k):JSON.stringify(chapter.variable||{});};
  chapter.putVariable=function(k,v){if(!chapter.variable)chapter.variable={};chapter.variable[k]=String(v);java.put(k,v);return true;};
  chapter.toJSON=function(){var data={};Object.keys(chapter).forEach(function(k){if(typeof chapter[k]!=='function')data[k]=chapter[k];});Object.keys(chapterFlags).forEach(function(k){data[k]=chapterFlags[k];});return data;};
  try {
    var value=(0,eval)(code);
    return JSON.stringify({value:value === undefined ? null : value,book:book,chapter:chapter});
  } finally { result=old[0];baseUrl=old[1];key=old[2];page=old[3];book=old[4];chapter=old[5]; }
}
var java={};
['androidId','ajax','getString','getStringList','getElements','put','setContent','encodeURI','base64Encode','base64Decode','hexDecodeToString','hexEncodeToString','md5Encode','md5Encode16','digestHex','HMacHex','getWebViewUA','getUserAgent','log','toast','longToast','getCookie','removeCookie','webView','timeFormatUTC'].forEach(function(n){
  java[n]=function(){return __call(n,Array.prototype.slice.call(arguments));};
});
java.getElement=function(rule){var values=java.getElements(rule);return values[0] || null;};
java.ajaxAll=function(urls){return __list(urls.map(function(url){return java.ajax(url);}));};
java.get=function(url,headers){
  if(arguments.length===1) return __call('get',[url]);
  return __response(java.ajax(url+','+JSON.stringify({headers:headers||{}})));
};
java.post=function(url,body,headers){return __response(java.ajax(url+','+JSON.stringify({method:'POST',body:body,headers:headers||{}})));};
java.connect=function(url){return __response(java.ajax(url));};
function __response(body){return {body:function(){return body;},toString:function(){return body;}};}
java.timeFormat=function(t){var d=new Date(Number(t));function p(n){return n<10?'0'+n:String(n);}return d.getFullYear()+'-'+p(d.getMonth()+1)+'-'+p(d.getDate())+' '+p(d.getHours())+':'+p(d.getMinutes())+':'+p(d.getSeconds());};
java.timeFormatUTC=java.timeFormat;
java.toNumChapter=function(t){return __call('toNumChapter',[String(t)]);};
java.randomUUID=function(){return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g,function(c){var r=Math.random()*16|0;return (c==='x'?r:(r&3|8)).toString(16);});};
var cache={get:function(k){return __call('cacheGet',[k]);},put:function(k,v){return __call('cachePut',[k,String(v)]);}};
var cookie={getKey:function(u,k){return __call('cookieGet',[u,k]);},getCookie:function(u){return __call('getCookie',[u]);},removeCookie:function(u){return __call('removeCookie',[u]);}};
var org={jsoup:{Jsoup:{parse:function(html,url){return __call('parseHtml',[String(html),url||'']);}}}};
java.startBrowserAwait=function(url,title){var response=__call('loginBrowser',[url,title||'书源登录']);return {body:function(){return response.body;},url:function(){return response.url;},code:function(){return 200;}};};
java.startBrowser=java.startBrowserAwait;
function __setupSource(){
 source.getKey=function(){return source.key;};source.getKey=source.getKey;
 source.getVariable=function(){return __call('cacheGet',['__sourceVariables']);};
 source.setVariable=function(v){return __call('cachePut',['__sourceVariables',String(v)]);};
 source.getLoginInfo=function(){return __call('loginInfo',[]);};
 source.putLoginInfo=function(v){return __call('loginInfoPut',[typeof v==='string'?v:JSON.stringify(v)]);};
 source.removeLoginInfo=function(){return __call('loginInfoPut',[null]);};
 source.putLoginHeader=function(v){return __call('loginHeaderPut',[typeof v==='string'?v:JSON.stringify(v)]);};
 source.getLoginHeader=function(){return __call('loginHeader',[]);};
 source.removeLoginHeader=function(){return __call('loginHeaderPut',[null]);};
 source.getLoginInfoMap=function(){var text=source.getLoginInfo();var v=text?JSON.parse(text):{};v.get=function(k){return this[k] || '';};return v;};
 source.put=function(k,v){return __call('cachePut',[k,String(v)]);};source.get=function(k){return __call('cacheGet',[k]);};
}
function __bytes(a) { a.toString=function(){return __call('bytesToText',[a]);}; return a; }
String.prototype.getBytes=function(){return __call('textToBytes',[String(this)]);};
var __base64={getDecoder:function(){return {decode:function(s){return __bytes(__call('base64ToBytes',[String(s)]));}};},getEncoder:function(){return {encodeToString:function(a){return __call('bytesToBase64',[a]);}};}};
var __arrays={copyOfRange:function(a,start,end){return __bytes(a.slice(start,end));}};
function __key(a,algorithm){return {bytes:a,algorithm:algorithm};}
function __iv(a){return {bytes:a};}
var __cipher={getInstance:function(algorithm){return {
 init:function(mode,key,iv){this.mode=mode;this.key=key.bytes;this.iv=iv?iv.bytes:[];},
 doFinal:function(a){return __bytes(__call('cipher',[algorithm,this.mode===1,this.key,this.iv,a]));}
};}};
var Packages={java:{lang:{String:String},util:{Base64:__base64,Arrays:__arrays}},javax:{crypto:{Cipher:__cipher,spec:{SecretKeySpec:__key,IvParameterSpec:__iv}}}};
function JavaImporter(){var self=this;this.importPackage=function(){for(var i=0;i<arguments.length;i++){var o=arguments[i];Object.keys(o).forEach(function(k){self[k]=o[k];});}};this.importPackage.apply(this,arguments);}
java.createSymmetricCrypto=function(algorithm,key,iv){
 var k=typeof key==='string'?key.getBytes():key, v=typeof iv==='string'?iv.getBytes():iv||[];
 function crypt(data,encrypt){return __bytes(__call('cipher',[algorithm,encrypt,k,v,data]));}
 return {encrypt:function(t){return crypt(typeof t==='string'?t.getBytes():t,true);},
 encryptBase64:function(t){return __call('bytesToBase64',[this.encrypt(t)]);},
 encryptHex:function(t){return this.encrypt(t).map(function(b){return ('0'+(b&255).toString(16)).slice(-2);}).join('');},
 decrypt:function(t){return crypt(typeof t==='string'?__call('base64ToBytes',[t]):t,false);},
 decryptStr:function(t){return this.decrypt(t).toString();}};
};

""".trimIndent()
