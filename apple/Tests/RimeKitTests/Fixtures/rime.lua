function fixture(input, segment)
  if input == "lua" and not os.execute and not os.exit and not io.popen and not package.loadlib then
    yield(Candidate("fixture", segment.start, segment._end, "验证", "Lua"))
  end
end
