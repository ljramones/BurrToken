#include "ggml-backend.h"
#include "llama.h"
#include <chrono>
#include <vector>
#include <iostream>
#include <sstream>
#include <fstream>
#include <stdexcept>
#include <filesystem>
#include <algorithm>
using namespace std;
using IDs=vector<llama_token>;
using Clock=chrono::steady_clock;
const llama_vocab *v;
string s,e;
int depth;
IDs expected;
void check(bool x){if(!x)throw runtime_error("native verification failed");}
string readfile(filesystem::path p){ifstream f(p,ios::binary);check(f.good());return string(istreambuf_iterator<char>(f),{});}
IDs tokenize(const string &t,bool bos=true,bool special=false){
    IDs r(t.size()+3);
    int count=llama_tokenize(v,t.data(),int(t.size()),r.data(),int(r.size()),bos,special);
    check(count>=0);r.resize(count);return r;
}
IDs encode(){
    if(depth==4096)return tokenize(s);
    auto a=tokenize(e),b=tokenize(s);
    IDs result;result.reserve(a.size()+b.size()-1);
    result.insert(result.end(),a.begin(),a.end());result.insert(result.end(),b.begin()+1,b.end());
    return result;
}
string unhex(const string &x){
    string out;
    for(size_t i=0;i<x.size();i+=2)out+=char(stoul(x.substr(i,2),nullptr,16));
    return out;
}
void replay(filesystem::path file,int count){
    ifstream f(file);string l;getline(f,l);int n=0;
    while(getline(f,l)){
        stringstream row(l);string x[7];
        for(auto &a:x)getline(row,a,'\t');
        auto r=tokenize(unhex(x[3]),x[1]=="1",x[2]=="1");
        stringstream csv(x[4]);string item;IDs want;
        while(getline(csv,item,','))want.push_back(stoi(item));
        check(r==want);
        for(int j=0;j<2;j++){
            string b(r.size()*160+32,'\0');
            int k=llama_detokenize(v,r.data(),r.size(),b.data(),b.size(),false,j);
            check(k>=0);b.resize(k);check(b==unhex(x[5+j]));
        }
        n++;
    }
    check(n==count);cout<<"verified "<<n<<" rows\n";
}
void interval(int n,string kind){
    vector<IDs> result(n);
    vector<const IDs*> sink(n);
    bool empty=kind=="empty";
    auto t=Clock::now();
    for(int i=0;i<n;i++){
        if(!empty)result[i]=encode();
        sink[i]=empty?&expected:&result[i];
    }
    auto ns=chrono::duration_cast<chrono::nanoseconds>(Clock::now()-t).count();
    for(auto p:sink)check(*p==expected);
    cout<<"{\"kind\":\""<<kind<<"\",\"n\":"<<n<<",\"ns\":"<<ns<<"}\n";
}
int main(int argc,char**argv){
    check(argc==6);
    auto cpu=ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);check(cpu!=nullptr);
    ggml_backend_dev_t devices[]={cpu,nullptr};
    auto p=llama_model_default_params();p.devices=devices;p.n_gpu_layers=0;p.vocab_only=true;
    auto m=llama_model_load_from_file(argv[1],p);check(m!=nullptr);v=llama_model_get_vocab(m);
    check(llama_vocab_n_tokens(v)==128256&&llama_vocab_eos(v)==128009);
    filesystem::path d=argv[2];string action=argv[3];depth=stoi(argv[4]);int n=stoi(argv[5]);
    s=readfile(d/"prompts/short-prefix.txt");e=readfile(d/"prompts/extra-prefix.txt");
    ifstream f(d/"prompts"/(depth==4096?"tokens-4k.csv":"tokens-32k.csv"));
    string l;getline(f,l);
    for(int i=0;i<depth;i++){check(bool(getline(f,l)));check(stoi(l)==i);expected.push_back(stoi(l.substr(l.find(',')+1)));}
    check(encode()==expected);
    if(action=="verify"){
        for(int round=0;round<2;round++){
            replay(d/"pinned.tsv",2660);replay(d/"oracle.tsv",496);
            if(!round)for(int j=0;j<8*n;j++)check(encode()==expected);
        }
    }else{
        for(int i=0;i<16;i++)interval(n,"warm");
        if(action=="diagnostic"){
            interval(n,"empty");interval(n/2,"half");for(int i=0;i<5;i++)interval(n,"probe");
        }else if(action=="tail"){for(int i=0;i<16*n;i++)interval(1,"latency");}
        else if(action=="sample"){for(int i=0;i<48;i++)interval(n,"measure");}
        else return 1;
    }
    llama_model_free(m);
}
