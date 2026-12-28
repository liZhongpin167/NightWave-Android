"use strict";
const module = {exports:{}}, exports = module.exports;
const jobs = [], pending = new Map();
let serial = 0, result;
function request(method,url,body,options={}) {
    return new Promise((resolve,reject)=>{
        const id=++serial;
        pending.set(id,{resolve,reject});
        jobs.push({id,method,url,body,headers:options.headers,params:options.params});
    });
}
const axios = {
    get:(url,o)=>request("GET",url,null,o),
    head:(url,o)=>request("HEAD",url,null,o),
    post:(url,b,o)=>request("POST",url,b,o)
};
function require(name) {
    if(name==="axios") return axios;
    if(name==="qs") return {stringify:o=>Object.keys(o).map(k=>encodeURIComponent(k)+"="+encodeURIComponent(o[k])).join("&")};
    throw Error("Unsupported module: "+name);
}
function respond(id,r) {
    const p=pending.get(id);
    pending.delete(id);
    if(r.error) p.reject(Error(r.error)); else p.resolve(r);
}
function poll(){
    return JSON.stringify(result || jobs.shift() || {});
}
async function invoke(name,args){
    try {
        const plugin=module.exports;
        if(name==="info") {
            if(typeof plugin.search!=="function" || typeof plugin.getMediaSource!=="function") throw Error();
            result={done:{name:plugin.platform,version:plugin.version,lyrics:typeof plugin.getLyric==="function"}};
        } else {
            const value=await plugin[name](...args);
            result={done:value??null};
        }
    } catch(e){ result={failed:true}; }
}
