#include "unicode.h"
#include <cstdio>
int main(){unsigned last=0xffffffff;for(uint32_t c=0;c<=0x10ffff;++c){unsigned f=unicode_cpt_flags_from_cpt(c).as_uint();if(f!=last){std::printf("%x %x\n",c,f);last=f;}}}
