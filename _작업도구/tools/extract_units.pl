use strict; use warnings; use utf8;
use Encode qw(decode encode);
my ($src,$outdir) = map { decode('UTF-8',$_) } @ARGV;
open(my $fh, "<:encoding(UTF-8)", encode('UTF-8',$src)) or die "open: $!";
my @lines = <$fh>; close $fh;
my ($in,$lang,@buf)=(0,'');
my %count;
for my $l (@lines) {
  if (!$in && $l =~ /^```(ini|systemd|unit)?\s*$/) { $in=1; $lang=$1//''; @buf=(); next; }
  if ($in && $l =~ /^```\s*$/) {
    $in=0;
    my ($first) = grep { /\S/ } @buf;
    if ($first && $first =~ /^#\s*([\w.-]+\.(?:container|network|volume))\b/) {
      my $name = $1; $count{$name}++;
      my $file = "$outdir/$name";
      if ($count{$name} > 1) { print "SKIP duplicate block for $name\n"; next; }
      open(my $o, ">:encoding(UTF-8)", encode('UTF-8',$file)) or die "write $file: $!";
      print $o @buf; close $o;
      print "WROTE $name (", scalar(@buf), " lines)\n";
    }
    next;
  }
  push @buf, $l if $in;
}
