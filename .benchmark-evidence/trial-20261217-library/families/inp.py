import sys
t=open(sys.argv[1],encoding='utf-8').read().split('\n__ggml_vocab_test__\n')
# file ends with separator; last element empty
t=t[:-1] if t[-1]=='' else t
open(sys.argv[2],'w').write(''.join(x.encode().hex()+'\n' for x in t))
