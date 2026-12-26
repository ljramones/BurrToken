//! BurrToken from Rust: encode and decode three texts with the tokenizer of a GGUF file.
//!
//!     BURRTOKEN_LIB_DIR=/path/to/library/folder cargo run --release -- model.gguf

use burrtoken::{Library, Options};

const TEXTS: [&str; 3] = [
    "Hello, world!",
    "BurrToken turns text into token IDs: 日本語, emoji 🚀, and code like x += 1;",
    "<|start_header_id|>user<|end_header_id|>\n\nHi there<|eot_id|>",
];

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let model = std::env::args().nth(1).ok_or("usage: example model.gguf")?;
    let library = Library::start()?;
    let tokenizer = library.open_gguf(&model)?;
    let encoder = tokenizer.new_encoder()?;
    let (bos, eos) = tokenizer.special_tokens()?;
    println!("definition {}", tokenizer.definition_id()?);
    println!("path {}", tokenizer.encoder_path()?);
    println!(
        "vocabulary {} bos {} eos {}",
        tokenizer.vocabulary_size()?,
        bos,
        eos
    );

    let options = Options {
        add_bos: true,
        parse_special: true,
        ..Default::default()
    };
    let mut same = true;
    for text in TEXTS {
        let ids = tokenizer.encode(text, options)?;
        same &= encoder.encode(text, options)? == ids;
        let words: Vec<String> = ids.iter().map(i32::to_string).collect();
        println!("ids {}", words.join(" "));
        println!("text {}", tokenizer.decode(&ids, false)?);
    }
    println!(
        "remembering encoder gives the same IDs: {}",
        if same { "yes" } else { "no" }
    );
    Ok(())
}
