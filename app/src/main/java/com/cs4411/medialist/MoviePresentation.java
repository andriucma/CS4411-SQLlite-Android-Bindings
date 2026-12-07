package com.cs4411.medialist;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.widget.ImageView;

import com.cs4411.medialist.MovieCatalog.Movie;

import java.util.List;

final class MoviePresentation {
    private MoviePresentation() {}

    static String releaseYear(Context context, Movie movie) {
        return movie.year() == null ? context.getString(R.string.unknown_year) : movie.year().toString();
    }

    static String yearAndGenres(Context context, Movie movie, List<String> genres) {
        String year = releaseYear(context, movie);
        if (genres.isEmpty()) {
            return year;
        }
        String genreList = String.join(context.getString(R.string.movie_genre_separator), genres);
        return context.getString(R.string.movie_year_and_genres, year, genreList);
    }

    static String synopsis(Context context, Movie movie) {
        String overview = movie.overview();
        return overview == null || overview.trim().isEmpty()
                ? context.getString(R.string.no_overview) : overview;
    }

    static void showPoster(ImageView image, Bitmap poster) {
        if (poster == null) {
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            image.setImageTintList(ColorStateList.valueOf(image.getContext().getColor(R.color.muted)));
            image.setImageResource(R.drawable.ic_film);
        } else {
            image.setImageTintList(null);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(poster);
        }
    }
}
