use strict; use warnings; use JSON::PP;
binmode(STDOUT, ':utf8');
my $path = shift;
open(my $fh, '<:raw', $path) or die "open: $!";
my (%types, %blocks); my $n = 0; my $first;
while (my $line = <$fh>) {
  chomp $line; next unless length $line;
  my $o = eval { decode_json($line) }; if (!$o) { $types{'<bad>'}++; next; }
  $n++;
  $first //= join(',', sort keys %$o);
  $types{ $o->{type} // 'undef' }++;
  my $msg = $o->{message} || {};
  my $c = $msg->{content};
  if (ref $c eq 'ARRAY') { for my $b (@$c) { $blocks{ ($msg->{role}//'?') . ':' . ($b->{type}//'?') }++ if ref $b eq 'HASH'; } }
  elsif (defined $c) { $blocks{ ($msg->{role}//'?') . ':str' }++; }
}
print "lines=$n\nfirst keys=$first\n";
print "types: ", join(', ', map {"$_=$types{$_}"} sort keys %types), "\n";
print "blocks: ", join(', ', map {"$_=$blocks{$_}"} sort keys %blocks), "\n";
