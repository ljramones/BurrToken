// Token attribute oracle: argv[1] vocab GGUF. Prints "id attr eog" for every token that is not plain NORMAL or is an end of generation.
#include "ggml-backend.h"
#include "llama.h"
#include <cstdio>
int main(int argc,char**argv){
  if(argc!=2)return 2;
  llama_log_set([](ggml_log_level,const char*,void*){},nullptr);
  auto cpu=ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);ggml_backend_dev_t dev[]={cpu,nullptr};
  auto mp=llama_model_default_params();mp.devices=dev;mp.n_gpu_layers=0;mp.vocab_only=true;
  auto m=llama_model_load_from_file(argv[1],mp);if(!m)return 1;
  auto v=llama_model_get_vocab(m);int n=llama_vocab_n_tokens(v);
  for(int i=0;i<n;i++){int a=llama_vocab_get_attr(v,i);bool e=llama_vocab_is_eog(v,i);if(a!=LLAMA_TOKEN_ATTR_NORMAL||e)printf("%d %d %d\n",i,a,e?1:0);}
}
