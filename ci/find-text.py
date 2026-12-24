"""Prints the middle of the first thing on screen whose text is the given words."""
import re
import sys

xml = open(sys.argv[1]).read()
for text, a, b, c, d in re.findall(r'text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
    if text.lower() == sys.argv[2].lower():
        print((int(a) + int(c)) // 2, (int(b) + int(d)) // 2)
        break
