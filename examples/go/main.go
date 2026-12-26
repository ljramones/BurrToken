// BurrToken from Go: encode and decode three texts with the tokenizer of a GGUF file.
//
//	CGO_LDFLAGS="-L$LIB -Wl,-rpath,$LIB" go run . model.gguf
package main

import (
	"fmt"
	"os"
	"slices"
	"strings"

	"github.com/ljramones/BurrToken/examples/go/burrtoken"
)

var texts = []string{
	"Hello, world!",
	"BurrToken turns text into token IDs: 日本語, emoji 🚀, and code like x += 1;",
	"<|start_header_id|>user<|end_header_id|>\n\nHi there<|eot_id|>",
}

func main() {
	if len(os.Args) != 2 {
		fmt.Fprintln(os.Stderr, "usage: example model.gguf")
		os.Exit(2)
	}
	if err := run(os.Args[1]); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}

func run(model string) error {
	library, err := burrtoken.Start()
	if err != nil {
		return err
	}
	tokenizer, err := library.OpenGGUF(model)
	if err != nil {
		return err
	}
	defer tokenizer.Close()
	encoder, err := tokenizer.NewEncoder()
	if err != nil {
		return err
	}
	defer encoder.Close()

	id, err := tokenizer.DefinitionID()
	if err != nil {
		return err
	}
	path, err := tokenizer.EncoderPath()
	if err != nil {
		return err
	}
	vocabulary, err := tokenizer.VocabularySize()
	if err != nil {
		return err
	}
	bos, eos, err := tokenizer.SpecialTokens()
	if err != nil {
		return err
	}
	fmt.Printf("definition %s\npath %s\nvocabulary %d bos %d eos %d\n", id, path, vocabulary, bos, eos)

	options := burrtoken.Options{AddBOS: true, ParseSpecial: true}
	same := true
	for _, text := range texts {
		ids, err := tokenizer.Encode(text, options)
		if err != nil {
			return err
		}
		remembered, err := encoder.Encode(text, options)
		if err != nil {
			return err
		}
		same = same && slices.Equal(ids, remembered)
		decoded, err := tokenizer.Decode(ids, false)
		if err != nil {
			return err
		}
		words := make([]string, len(ids))
		for i, v := range ids {
			words[i] = fmt.Sprint(v)
		}
		fmt.Printf("ids %s\ntext %s\n", strings.Join(words, " "), decoded)
	}
	answer := "no"
	if same {
		answer = "yes"
	}
	fmt.Printf("remembering encoder gives the same IDs: %s\n", answer)
	return nil
}
