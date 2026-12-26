// Any-vocabulary oracle: argv[1] vocab GGUF, argv[2] file of hex lines, argv[3] parse_special (0/1). Prints IDs per line.
#include "ggml-backend.h"
#include "llama.h"
#include <fstream>
#include <iostream>
#include <string>
#include <vector>
static std::string unhex(const std::string& x){std::string o;for(size_t i=0;i+1<x.size();i+=2)o+=char(std::stoul(x.substr(i,2),nullptr,16));return o;}
int main(int argc,char**argv){
  if(argc!=4)return 2;
  llama_log_set([](ggml_log_level,const char*,void*){},nullptr);
  auto cpu=ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);ggml_backend_dev_t dev[]={cpu,nullptr};
  auto mp=llama_model_default_params();mp.devices=dev;mp.n_gpu_layers=0;mp.vocab_only=true;
  auto m=llama_model_load_from_file(argv[1],mp);if(!m){std::cerr<<"load\n";return 1;}
  auto v=llama_model_get_vocab(m);int parse=std::stoi(argv[3]);
  std::ifstream in(argv[2]);std::string line;
  while(std::getline(in,line)){auto t=unhex(line);std::vector<int> ids(t.size()*2+8);
    int n=llama_tokenize(v,t.data(),int(t.size()),ids.data(),int(ids.size()),false,parse);
    if(n<0){std::cout<<"ERR\n";continue;}
    for(int i=0;i<n;i++){if(i)std::cout<<' ';std::cout<<ids[i];}std::cout<<'\n';}
}
