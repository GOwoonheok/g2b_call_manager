use strict; use warnings; use JSON::PP;
binmode(STDOUT, ':utf8');
my ($path) = @ARGV;
open(my $fh, '<:raw', $path) or die "open: $!";
my $step = 0;
sub clip { my ($s, $n) = @_; $s = '' unless defined $s; $s =~ s/\r//g; return length($s) > $n ? substr($s, 0, $n) . " …[+" . (length($s) - $n) . " chars]" : $s; }
while (my $line = <$fh>) {
  chomp $line; next unless length $line;
  my $o = eval { decode_json($line) } or next;
  my $t = $o->{type} // '';
  my $msg = $o->{message} || {};
  my $c = $msg->{content};
  if ($t eq 'assistant' && ref $c eq 'ARRAY') {
    $step++;
    my $ts = $o->{timestamp} // '';
    for my $b (@$c) {
      next unless ref $b eq 'HASH';
      my $bt = $b->{type} // '';
      if ($bt eq 'thinking') {
        my $th = $b->{thinking} // '';
        print "\n##[$step $ts] THINKING\n", clip($th, 6000), "\n" if length $th;
      } elsif ($bt eq 'text') {
        print "\n##[$step $ts] TEXT\n", clip($b->{text}, 6000), "\n";
      } elsif ($bt eq 'tool_use') {
        my $in = $b->{input} || {};
        my $s = $in->{command} // $in->{file_path} // $in->{url} // $in->{pattern} // $in->{query} // JSON::PP->new->canonical->encode($in);
        print "\n##[$step $ts] TOOL ", ($b->{name} // '?'), ": ", clip($s, 700), "\n";
      }
    }
  } elsif ($t eq 'user' && ref $c eq 'ARRAY') {
    for my $b (@$c) {
      next unless ref $b eq 'HASH' && ($b->{type} // '') eq 'tool_result';
      my $r = $b->{content};
      if (ref $r eq 'ARRAY') { $r = join("\n", map { ref $_ eq 'HASH' ? ($_->{text} // '') : '' } @$r); }
      print "   -> RESULT: ", clip($r, 350), "\n";
    }
  }
}
