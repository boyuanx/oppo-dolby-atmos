// Build with the Android 17 platform/build/blueprint parser package.
package main

import (
	"fmt"
	"github.com/google/blueprint/parser"
	"os"
)

func main() {
	if len(os.Args) < 2 {
		os.Exit(64)
	}
	for _, path := range os.Args[1:] {
		f, err := os.Open(path)
		if err != nil {
			panic(err)
		}
		bp, errors := parser.ParseAndEval(path, f, parser.NewScope(nil))
		f.Close()
		if len(errors) != 0 {
			panic(errors)
		}
		fmt.Printf("%s parsed %d definitions\n", path, len(bp.Defs))
	}
}
