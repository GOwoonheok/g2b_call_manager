use strict; use warnings; use JSON::PP;
binmode(STDOUT, ':utf8');
my ($path, $label) = @ARGV;
open(my $fh, '<:raw', $path) or die;
my @lines = <$fh>;
my $count_tool = 0; my $count_write = 0; my @recent;
for my $line (@lines) {
  my $o = eval { decode_json($line) } or next;
  next unless ($o->{type} // '') eq 'assistant';
  my $c = ($o->{message} || {})->{content};
  next unless ref $c eq 'ARRAY';
  for my $b (@$c) {
    next unless ref $b eq 'HASH' && ($b->{type} // '') eq 'tool_use';
    $count_tool++;
    my $in = $b->{input} || {};
    my $s = $in->{command} // $in->{file_path} // $in->{url} // $in->{query} // $in->{pattern} // '';
    $count_write++ if ($b->{name} // '') eq 'Write' || ($b->{name} // '') eq 'Edit' || ($s =~ /cat\s*>>?\s/);
    push @recent, ($o->{timestamp} // '') . ' ' . ($b->{name} // '?') . ': ' . substr($s =~ s/\s+/ /gr, 0, 150);
    shift @recent while @recent > 2;
  }
}
print "== $label: tool_calls=$count_tool writes~=$count_write\n";
print "   $_\n" for @recent;
