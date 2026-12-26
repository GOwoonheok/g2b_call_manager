use strict; use warnings; use utf8;
use File::Basename; use Encode qw(decode encode);
binmode(STDOUT, ":utf8");
my @files = map { decode('UTF-8', $_) } @ARGV; my ($total,$bad)=(0,0); my %seen;
for my $f (@files) {
  open(my $fh, "<:encoding(UTF-8)", encode('UTF-8',$f)) or do { print "CANNOT OPEN $f\n"; next };
  local $/; my $t = <$fh>; close $fh;
  my $dir = dirname($f);
  $t =~ s/```.*?```//gs;
  while ($t =~ /\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g) {
    my $l = $1; next if $l =~ m{^(https?:|mailto:|#)};
    my $p = $l; $p =~ s/#.*$//; next if $p eq '';
    $total++;
    my $full = "$dir/$p";
    unless (-e encode('UTF-8',$full)) { $bad++; print "BROKEN: $f -> $l\n" unless $seen{"$f|$l"}++; }
  }
}
print "checked=$total broken=$bad\n";
