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
struct Texts{vector<string> text;vector<IDs> ids;};
Texts warmed,scored;
bool unseen;
size_t ring=0,next_text=0;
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
uint32_t word(istream &f){unsigned char b[4];f.read((char*)b,4);check(f.good());return uint32_t(b[0])<<24|uint32_t(b[1])<<16|uint32_t(b[2])<<8|b[3];}
vector<string> documents(filesystem::path p){
    ifstream f(p,ios::binary);check(f.good());vector<string> out;
    while(f.peek()!=EOF){string x(word(f),0);f.read(x.data(),x.size());check(f.good());out.push_back(move(x));}
    return out;
}
Texts texts(filesystem::path d,string name){
    Texts t;t.text=documents(d/"unseen"/(name+".docs"));
    ifstream f(d/"unseen"/(name+".ids"),ios::binary);check(f.good());
    for(size_t i=0;i<t.text.size();i++){IDs x(word(f));for(auto &a:x)a=word(f);t.ids.push_back(move(x));}
    check(f.peek()==EOF);return t;
}
void put(ostream &f,uint32_t x){char b[]={char(x>>24),char(x>>16),char(x>>8),char(x)};f.write(b,4);}
// Write the reference IDs once. Every worker compares against these.
void reference(filesystem::path d){
    for(string name:{"4096-warm","4096-scored","32768-warm","32768-scored"}){
        auto p=d/"unseen"/(name+".ids");check(!filesystem::exists(p));ofstream f(p,ios::binary);size_t total=0,docs=0;
        for(auto &x:documents(d/"unseen"/(name+".docs"))){auto r=tokenize(x);put(f,r.size());for(auto a:r)put(f,a);total+=r.size();docs++;}
        f.flush();check(f.good());cout<<name<<" documents "<<docs<<" ids "<<total<<"\n";
    }
}
void interval(int n,string kind){
    vector<IDs> result(n);
    vector<const IDs*> sink(n);
    bool empty=kind=="empty";
    vector<const string*> in(n);vector<const IDs*> want(n,&expected);
    if(unseen&&!empty)for(int i=0;i<n;i++){
        Texts &t=kind=="warm"?warmed:scored;
        size_t k=kind=="warm"?ring++%t.text.size():next_text++;
        in[i]=&t.text.at(k);want[i]=&t.ids.at(k);
    }
    auto t=Clock::now();
    for(int i=0;i<n;i++){
        if(!empty)result[i]=unseen?tokenize(*in[i]):encode();
        sink[i]=empty?&expected:&result[i];
    }
    auto ns=chrono::duration_cast<chrono::nanoseconds>(Clock::now()-t).count();
    for(int i=0;i<n;i++)check(*sink[i]==*want[i]);
    cout<<"{\"kind\":\""<<kind<<"\",\"n\":"<<n<<",\"ns\":"<<ns<<"}\n";
}
int main(int argc,char**argv){
    check(argc==9);
    auto cpu=ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);check(cpu!=nullptr);
    ggml_backend_dev_t devices[]={cpu,nullptr};
    auto p=llama_model_default_params();p.devices=devices;p.n_gpu_layers=0;p.vocab_only=true;
    auto m=llama_model_load_from_file(argv[1],p);check(m!=nullptr);v=llama_model_get_vocab(m);
    check(llama_vocab_n_tokens(v)==128256&&llama_vocab_eos(v)==128009);
    filesystem::path d=argv[2];string action=argv[3];string workload=argv[4];depth=stoi(workload);unseen=workload.ends_with("-unseen");int warm=stoi(argv[5]),n=stoi(argv[6]),probe=stoi(argv[7]),tails=stoi(argv[8]);
    if(action=="reference"){reference(d);return 0;}
    s=readfile(d/"prompts/short-prefix.txt");e=readfile(d/"prompts/extra-prefix.txt");
    ifstream f(d/"prompts"/(depth==4096?"tokens-4k.csv":"tokens-32k.csv"));
    string l;getline(f,l);
    for(int i=0;i<depth;i++){check(bool(getline(f,l)));check(stoi(l)==i);expected.push_back(stoi(l.substr(l.find(',')+1)));}
    check(encode()==expected);
    if(action=="verify"){
        for(int round=0;round<2;round++){
            replay(d/"pinned.tsv",2660);replay(d/"oracle.tsv",496);
            if(!round)for(int j=0;j<512;j++)check(encode()==expected);
        }
        for(string name:{"4096-warm","4096-scored","32768-warm","32768-scored"}){
            auto t=texts(d,name);for(size_t i=0;i<t.text.size();i++)check(tokenize(t.text[i])==t.ids[i]);
            cout<<"verified "<<name<<" "<<t.text.size()<<"\n";
        }
    }else{
        if(unseen){warmed=texts(d,to_string(depth)+"-warm");scored=texts(d,to_string(depth)+"-scored");}
        for(int i=0;i<16;i++)interval(warm,"warm");
        if(action=="diagnostic"){
            interval(n,"empty");interval(probe/2,"half");for(int i=0;i<5;i++)interval(probe,"probe");
        }else if(action=="tail"){for(int i=0;i<tails;i++)interval(1,"latency");}
        else if(action=="sample"){for(int i=0;i<48;i++)interval(n,"measure");}
        else return 1;
    }
    llama_model_free(m);
}
