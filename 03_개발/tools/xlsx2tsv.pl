#!/usr/bin/perl
# 사용: perl xlsx2tsv.pl <압축을 푼 xlsx 폴더> > out.tsv   (첫 시트, 헤더 포함, 탭/개행은 공백으로)
use strict; use warnings; use utf8;
binmode(STDOUT, ':utf8');
my $d = shift or die "usage: xlsx2tsv.pl <dir>\n";
sub slurp { my $f = shift; open(my $h, '<:encoding(UTF-8)', $f) or die "$f: $!"; local $/; my $c = <$h>; close $h; return $c; }
sub unesc { my $s = shift; $s =~ s/&lt;/</g; $s =~ s/&gt;/>/g; $s =~ s/&quot;/"/g; $s =~ s/&apos;/'/g; $s =~ s/&amp;/&/g; $s =~ s/&#(\d+);/chr($1)/ge; return $s; }
my @ss;
if (-f "$d/xl/sharedStrings.xml") {
  my $x = slurp("$d/xl/sharedStrings.xml");
  while ($x =~ m{<si>(.*?)</si>}sg) { my $si = $1; my $t = ''; while ($si =~ m{<t[^>]*>(.*?)</t>}sg) { $t .= $1 } push @ss, unesc($t); }
}
sub col2n { my $c = shift; my $n = 0; $n = $n * 26 + (ord($_) - 64) for split //, $c; return $n - 1; }
my $s = slurp("$d/xl/worksheets/sheet1.xml");
while ($s =~ m{<row\b[^>]*>(.*?)</row>}sg) {
  my $row = $1; my @v;
  while ($row =~ m{<c r="([A-Z]+)\d+"([^>]*?)(?:/>|>(.*?)</c>)}sg) {
    my ($col, $attr, $body) = ($1, $2, $3 // '');
    my $val = '';
    if ($attr =~ /t="s"/ && $body =~ m{<v>(\d+)</v>}) { $val = $ss[$1] // ''; }
    elsif ($attr =~ /t="inlineStr"/) { $val = ''; while ($body =~ m{<t[^>]*>(.*?)</t>}sg) { $val .= unesc($1) } }
    elsif ($body =~ m{<v>(.*?)</v>}s) { $val = unesc($1); }
    $val =~ s/[\t\r\n]+/ /g;
    $v[col2n($col)] = $val;
  }
  next unless @v;
  print join("\t", map { defined $_ ? $_ : '' } @v), "\n";
}
